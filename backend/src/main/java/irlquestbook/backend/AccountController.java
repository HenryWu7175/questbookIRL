package irlquestbook.backend;

import irlquestbook.shared.Limits;
import irlquestbook.shared.Profile;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.OAuth2AuthenticatedPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** Every operation is scoped to a revocable session created after a successful TOTP check. */
@RestController
@RequestMapping("/api/v1/me")
class AccountController {
    private final JdbcTemplate db;

    AccountController(JdbcTemplate db) {
        this.db = db;
    }

    record Device(UUID id, String name, String created, String expires, boolean current) {}

    record Identity(UUID id, String email, String name, String avatar, List<Device> devices) {}

    record Change(String name, Profile.Avatar avatar) {}

    /** Bind a sensitive browser operation to a live session, account and action. */
    @PostMapping("/intent/{action}")
    Map<String, String> intent(
            @AuthenticationPrincipal OAuth2AuthenticatedPrincipal user,
            @PathVariable("action") String action) {
        if (!Set.of("PASSWORD", "DELETE").contains(action))
            throw ApiErrors.invalid("Unsupported account action.");
        String proof = Authenticator.encode(Authenticator.random(32));
        db.update(
                "UPDATE account_sessions SET intent=?,intent_digest=?,intent_until=now()+interval"
                        + " '5 minutes' WHERE id=?",
                action,
                Authenticator.digest(proof),
                session(user));
        return Map.of("proof", proof);
    }

    private UUID account(OAuth2AuthenticatedPrincipal user) {
        return UUID.fromString(user.getName());
    }

    private UUID session(OAuth2AuthenticatedPrincipal user) {
        return UUID.fromString(user.getAttribute("session"));
    }

    /** This response doubles as the export of public profile and session metadata. */
    @GetMapping
    Identity me(@AuthenticationPrincipal OAuth2AuthenticatedPrincipal user) {
        UUID id = account(user), here = session(user);
        var devices =
                db.query(
                        """
                        SELECT id,device,created_at,expires_at FROM account_sessions
                        WHERE account_id=? AND expires_at>now() ORDER BY created_at DESC
                        """,
                        (r, n) ->
                                new Device(
                                        r.getObject(1, UUID.class),
                                        r.getString(2),
                                        r.getTimestamp(3).toInstant().toString(),
                                        r.getTimestamp(4).toInstant().toString(),
                                        here.equals(r.getObject(1, UUID.class))),
                        id);
        var profiles =
                db.query(
                        """
SELECT s.email,coalesce(a.display_name,s.email),a.avatar
FROM accounts a JOIN account_sessions s ON a.id=s.account_id WHERE a.id=? AND s.id=?
""",
                        (r, n) ->
                                new Identity(
                                        id,
                                        r.getString(1),
                                        r.getString(2),
                                        r.getString(3),
                                        devices),
                        id,
                        here);
        if (profiles.isEmpty()) throw LoginController.denied();
        return profiles.getFirst();
    }

    @PutMapping
    Identity edit(
            @AuthenticationPrincipal OAuth2AuthenticatedPrincipal user,
            @RequestBody Change change) {
        String name = change.name();
        if (name == null
                || name.isBlank()
                || name.codePointCount(0, name.length()) > Limits.MAX_NAME
                || name.codePoints().anyMatch(Character::isISOControl)
                || change.avatar() == null)
            throw ApiErrors.invalid("Choose a display name and avatar.");
        db.update(
                "UPDATE accounts SET display_name=?,avatar=? WHERE id=?",
                name.strip(),
                change.avatar().name(),
                account(user));
        return me(user);
    }

    @DeleteMapping("/devices/{id}")
    void revoke(
            @AuthenticationPrincipal OAuth2AuthenticatedPrincipal user,
            @PathVariable("id") UUID id) {
        db.update("DELETE FROM account_sessions WHERE account_id=? AND id=?", account(user), id);
    }

    @DeleteMapping("/session")
    void logout(@AuthenticationPrincipal OAuth2AuthenticatedPrincipal user) {
        revoke(user, session(user));
    }
}
