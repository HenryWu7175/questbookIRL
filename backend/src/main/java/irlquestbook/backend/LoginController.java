package irlquestbook.backend;

import static irlquestbook.backend.Authenticator.*;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.*;

/** A provider token is a first factor only. Each successful login consumes a new TOTP step. */
@RestController
@RequestMapping("/api/v1")
class LoginController {
    private final JdbcTemplate db;
    private final Authenticator totp;
    private final ProviderAccounts provider;
    private final String project, apiKey;

    LoginController(
            JdbcTemplate db,
            Authenticator totp,
            ProviderAccounts provider,
            @Value("${QUESTBOOK_PROJECT_ID:}") String project,
            @Value("${QUESTBOOK_API_KEY:}") String apiKey) {
        this.db = db;
        this.totp = totp;
        this.provider = provider;
        this.project = project;
        this.apiKey = apiKey;
    }

    @GetMapping("/portal")
    Map<String, String> config() {
        if (!totp.enabled() || project.isBlank() || apiKey.isBlank()) throw disabled();
        return Map.of(
                "projectId", project, "apiKey", apiKey, "authDomain", project + ".firebaseapp.com");
    }

    private ApiErrors.Rejection disabled() {
        return new ApiErrors.Rejection(
                HttpStatus.SERVICE_UNAVAILABLE,
                "NOT_CONFIGURED",
                "Account sign-in is unavailable.");
    }

    static ApiErrors.Rejection denied() {
        return new ApiErrors.Rejection(
                HttpStatus.UNAUTHORIZED, "INVALID_LOGIN", "Check your code or start again.");
    }

    record Input(String code, String challenge, boolean enroll, String action, String proof) {}

    record Exchange(String code, String verifier, String device) {}

    record Factor(byte[] active, byte[] pending, long last, boolean locked, boolean usable) {}

    /** Serialize attempts per identity across Cloud Run instances, including initial enrollment. */
    private Factor lock(Jwt jwt) {
        if (!totp.enabled()) throw disabled();
        if (jwt.getClaim("auth_time") instanceof Number since
                && since.longValue() < Instant.now().getEpochSecond() - 600) throw denied();
        String issuer = jwt.getIssuer().toString(), uid = jwt.getSubject();
        db.update(
                "INSERT INTO factors(issuer,subject) VALUES (?,?) ON CONFLICT DO NOTHING",
                issuer,
                uid);
        Factor factor =
                db.queryForObject(
                        """
SELECT ciphertext,pending,last_step,retry_at>now(),pending_until>now() AND pending_login=?
FROM factors WHERE issuer=? AND subject=? FOR UPDATE
""",
                        (r, i) ->
                                new Factor(
                                        r.getBytes(1),
                                        r.getBytes(2),
                                        r.getLong(3),
                                        r.getBoolean(4),
                                        r.getBoolean(5)),
                        digest(jwt.getTokenValue()),
                        issuer,
                        uid);
        if (factor.locked())
            throw new ApiErrors.Rejection(
                    HttpStatus.TOO_MANY_REQUESTS, "WAIT", "Wait five minutes before retrying.");
        return factor;
    }

    private ApiErrors.Rejection failed(Jwt jwt) {
        db.update(
                """
                UPDATE factors SET failures=(failures+1)%5,
                retry_at=CASE WHEN failures>=4 THEN now()+interval '5 minutes' END
                WHERE issuer=? AND subject=?
                """,
                jwt.getIssuer().toString(), jwt.getSubject());
        return denied();
    }

    @PostMapping("/auth/start")
    @Transactional(noRollbackFor = ApiErrors.Rejection.class)
    Map<String, String> start(@AuthenticationPrincipal Jwt jwt) {
        Factor f = lock(jwt);
        String issuer = jwt.getIssuer().toString(), uid = jwt.getSubject();
        if (f.active() != null) return Map.of("step", "verify");
        byte[] seed = random(20);
        db.update(
                """
UPDATE factors SET pending=?,pending_login=?,pending_until=now()+interval '10 minutes'
WHERE issuer=? AND subject=?
""",
                totp.protect(seed, "pending:" + issuer + ":" + uid, true),
                digest(jwt.getTokenValue()),
                issuer,
                uid);
        return enrollment(seed, jwt.getClaimAsString("email"));
    }

    @PostMapping("/auth/confirm")
    @Transactional(noRollbackFor = ApiErrors.Rejection.class)
    Map<String, Object> confirm(@AuthenticationPrincipal Jwt jwt, @RequestBody Input input) {
        if (input.challenge() == null || !input.challenge().matches("[A-Za-z0-9_-]{43}"))
            throw ApiErrors.invalid("Missing desktop challenge.");
        Factor f = lock(jwt);
        String issuer = jwt.getIssuer().toString(),
                uid = jwt.getSubject(),
                context = issuer + ":" + uid;
        boolean setup = input.enroll();
        if (setup ? f.active() != null || !f.usable() : f.active() == null) throw denied();
        byte[] seed =
                totp.protect(
                        setup ? f.pending() : f.active(),
                        setup ? "pending:" + context : context,
                        false);
        long step =
                match(
                        seed,
                        input.code(),
                        Instant.now().getEpochSecond() / 30,
                        setup ? -1 : f.last());
        if (step < 0) throw failed(jwt);
        if (input.action() != null) {
            if (setup
                    || input.proof() == null
                    || !Set.of("DELETE", "PASSWORD").contains(input.action())
                    || db.update(
                                    """
UPDATE account_sessions SET intent_digest=NULL WHERE account_id=(SELECT id FROM accounts WHERE issuer=? AND subject=?) AND intent=? AND intent_digest=?
  AND intent_until>now() AND expires_at>now()
""",
                                    issuer,
                                    uid,
                                    input.action(),
                                    digest(input.proof()))
                            != 1) throw denied();
        }
        db.update(
                """
UPDATE factors SET ciphertext=?,last_step=?,failures=0,retry_at=NULL,
pending=NULL,pending_login=NULL,pending_until=NULL,activated_at=coalesce(activated_at,now())
WHERE issuer=? AND subject=?
""",
                totp.protect(seed, context, true),
                step,
                issuer,
                uid);
        db.update(
                "INSERT INTO accounts(id,issuer,subject) VALUES(?,?,?) ON CONFLICT DO NOTHING",
                UUID.randomUUID(),
                issuer,
                uid);
        UUID user =
                db.queryForObject(
                        "SELECT id FROM accounts WHERE issuer=? AND subject=?",
                        UUID.class,
                        issuer,
                        uid);
        if (input.action() != null) {
            if (input.action().equals("DELETE")) {
                provider.delete(jwt.getTokenValue(), apiKey);
                db.update("DELETE FROM accounts WHERE id=?", user);
                db.update("DELETE FROM factors WHERE issuer=? AND subject=?", issuer, uid);
            } else {
                db.update("DELETE FROM login_codes WHERE account_id=?", user);
                db.update("DELETE FROM account_sessions WHERE account_id=?", user);
            }
            return Map.of("code", input.action());
        }
        String code = encode(random(32));
        db.update("DELETE FROM login_codes WHERE expires_at<=now()");
        db.update(
                "INSERT INTO login_codes(digest,account_id,challenge,email) VALUES(?,?,?,?)",
                digest(code),
                user,
                input.challenge(),
                jwt.getClaimAsString("email"));
        return Map.of("code", code);
    }

    /** A stolen redirect is useless without the verifier held in the desktop process. */
    @PostMapping("/exchange")
    @Transactional
    Map<String, String> exchange(@RequestBody Exchange exchange) {
        if (exchange.code() == null
                || exchange.verifier() == null
                || !exchange.verifier().matches("[A-Za-z0-9_-]{43}")
                || exchange.device() == null
                || !exchange.device().matches("[a-zA-Z0-9 ._-]{1,64}")) throw denied();
        String token = "qb_" + encode(random(32));
        db.update("DELETE FROM account_sessions WHERE expires_at<=now()");
        int created =
                db.update(
                        """
WITH redeemed AS (DELETE FROM login_codes WHERE digest=? AND challenge=? AND expires_at>now()
    RETURNING account_id,email)
INSERT INTO account_sessions(id,digest,device,account_id,email) SELECT ?,?,?,account_id,email FROM redeemed
""",
                        digest(exchange.code()),
                        digest(exchange.verifier()),
                        UUID.randomUUID(),
                        digest(token),
                        exchange.device());
        if (created != 1) throw denied();
        return Map.of("token", token);
    }
}
