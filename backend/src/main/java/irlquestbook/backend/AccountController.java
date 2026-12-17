package irlquestbook.backend;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** Resolve only the authenticated caller. Never identify an account by mutable email. */
@RestController
class AccountController {
    private final JdbcTemplate db;

    AccountController(JdbcTemplate db) {
        this.db = db;
    }

    record Identity(UUID id, String email) {}

    @GetMapping("/api/v1/me")
    Identity me(@AuthenticationPrincipal Jwt token) {
        String issuer = token.getIssuer().toString();
        String subject = token.getSubject();
        db.update(
                "INSERT INTO accounts(id,issuer,subject) VALUES (?,?,?) ON CONFLICT"
                    + " (issuer,subject) DO NOTHING",
                UUID.randomUUID(),
                issuer,
                subject);
        var id =
                db.queryForObject(
                        "SELECT id FROM accounts WHERE issuer=? AND subject=?",
                        UUID.class,
                        issuer,
                        subject);
        return new Identity(id, token.getClaimAsString("email"));
    }
}
