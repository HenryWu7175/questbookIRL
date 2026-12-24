package irlquestbook.backend;

import static irlquestbook.backend.ApiErrors.*;
import static irlquestbook.backend.PagePermissions.forbidden;

import irlquestbook.shared.CloudPage.Snapshot;
import irlquestbook.shared.PageAccess.Role;
import irlquestbook.shared.Sharing.*;

import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.OAuth2AuthenticatedPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** Email invitations grant durable membership only after acceptance. Links remain temporary. */
@RestController
@RequestMapping("/api/v1")
@Transactional
class SharingController {
    private final JdbcTemplate db;
    private final PagePermissions permissions;
    private final PageMembershipController members;
    private final OwnedPageController pages;

    SharingController(
            JdbcTemplate db,
            PagePermissions permissions,
            PageMembershipController members,
            OwnedPageController pages) {
        this.db = db;
        this.permissions = permissions;
        this.members = members;
        this.pages = pages;
    }

    private UUID owner(OAuth2AuthenticatedPrincipal user, UUID id) {
        UUID actor = UUID.fromString(user.getName());
        permissions.require(actor, id).requireOwner();
        return actor;
    }

    /** Use the verified address from the current MFA session, never client-supplied identity. */
    private String email(OAuth2AuthenticatedPrincipal user) {
        return db.queryForObject(
                        "SELECT email FROM account_sessions WHERE id=? AND account_id=?",
                        String.class,
                        UUID.fromString(user.getAttribute("session")),
                        UUID.fromString(user.getName()))
                .toLowerCase(Locale.ROOT);
    }

    private static void check(Role role) {
        if (role == null || role == Role.OWNER)
            throw invalid("Choose viewer, commenter or editor.");
    }

    @GetMapping("/me/pages/{id}/sharing")
    Access sharing(
            @AuthenticationPrincipal OAuth2AuthenticatedPrincipal user,
            @PathVariable("id") UUID id) {
        UUID actor = UUID.fromString(user.getName());
        var access = permissions.require(actor, id);
        access.requireOwner();
        var pending =
                db.query(
                        """
                        SELECT id,email,role,expires_at FROM page_invites
                        WHERE owner_id=? AND page_id=? AND expires_at>now() ORDER BY email
                        """,
                        (r, n) ->
                                new Pending(
                                        r.getObject(1, UUID.class),
                                        r.getString(2),
                                        Role.valueOf(r.getString(3)),
                                        r.getTimestamp(4).toInstant().toString()),
                        actor,
                        id);
        var link =
                db.query(
                        """
SELECT role,expires_at FROM page_links WHERE owner_id=? AND page_id=? AND expires_at>now()
""",
                        (r, n) ->
                                new Link(
                                        Role.valueOf(r.getString(1)),
                                        r.getTimestamp(2).toInstant().toString()),
                        actor,
                        id);
        return new Access(
                access.revision(),
                members.members(user, id),
                pending,
                link.isEmpty() ? null : link.getFirst());
    }

    @PostMapping("/me/pages/{id}/invitations")
    void invite(
            @AuthenticationPrincipal OAuth2AuthenticatedPrincipal user,
            @PathVariable("id") UUID id,
            @RequestBody Invite input) {
        UUID actor = owner(user, id);
        check(input.role());
        String address =
                input.email() == null ? "" : input.email().strip().toLowerCase(Locale.ROOT);
        if (address.length() > 254
                || !address.matches("[^@\\s\\p{Cntrl}]+@[^@\\s\\p{Cntrl}]+")
                || address.equals(email(user))) throw invalid("Enter another account's email.");
        db.update(
                "DELETE FROM page_invites WHERE owner_id=? AND page_id=? AND expires_at<=now()",
                actor,
                id);
        // Repeating an invitation preserves the ID. A changed role needs fresh consent.
        if (db.update(
                                """
INSERT INTO page_invites(id,owner_id,page_id,email,role) VALUES(?,?,?,?,?)
ON CONFLICT(owner_id,page_id,email) DO UPDATE SET role=excluded.role,id=excluded.id,expires_at=excluded.expires_at
WHERE page_invites.role<>excluded.role
""",
                                UUID.randomUUID(),
                                actor,
                                id,
                                address,
                                input.role().name())
                        > 0
                && db.queryForObject(
                                "SELECT count(*) FROM page_invites WHERE owner_id=? AND page_id=?",
                                Integer.class,
                                actor,
                                id)
                        > 100) throw invalid("Too many pending invitations.");
    }

    @DeleteMapping("/me/pages/{id}/invitations/{invite}")
    void cancel(
            @AuthenticationPrincipal OAuth2AuthenticatedPrincipal user,
            @PathVariable("id") UUID id,
            @PathVariable("invite") UUID invite) {
        UUID actor = owner(user, id);
        db.update(
                "DELETE FROM page_invites WHERE owner_id=? AND page_id=? AND id=?",
                actor,
                id,
                invite);
    }

    @GetMapping("/me/invitations")
    List<Invitation> inbox(@AuthenticationPrincipal OAuth2AuthenticatedPrincipal user) {
        return db.query(
                """
SELECT i.id,graph->>'name',coalesce(display_name,'QuestBook member'),role,expires_at
FROM page_invites i JOIN owned_pages USING(owner_id,page_id) JOIN accounts a ON a.id=i.owner_id
WHERE i.email=? AND expires_at>now() ORDER BY expires_at
""",
                (r, n) ->
                        new Invitation(
                                r.getObject(1, UUID.class),
                                r.getString(2),
                                r.getString(3),
                                Role.valueOf(r.getString(4)),
                                r.getTimestamp(5).toInstant().toString()),
                email(user));
    }

    @DeleteMapping("/me/invitations/{invite}")
    void decline(
            @AuthenticationPrincipal OAuth2AuthenticatedPrincipal user,
            @PathVariable("invite") UUID invite) {
        if (db.update("DELETE FROM page_invites WHERE id=? AND email=?", invite, email(user)) != 1)
            throw missing();
    }

    /** Serialize acceptance with role changes, link management, page deletion and transfer. */
    @PostMapping("/me/invitations/{invite}/accept")
    void accept(
            @AuthenticationPrincipal OAuth2AuthenticatedPrincipal user,
            @PathVariable("invite") UUID invite) {
        String address = email(user);
        UUID actor = UUID.fromString(user.getName());
        var result =
                db.query(
                        """
SELECT owner_id,page_id FROM page_invites JOIN owned_pages p USING(owner_id,page_id)
WHERE id=? AND email=? FOR UPDATE OF p
""",
                        (r, n) -> List.of(r.getObject(1, UUID.class), r.getObject(2, UUID.class)),
                        invite,
                        address);
        if (result.isEmpty()) throw missing();
        UUID owner = result.getFirst().getFirst(), id = result.getFirst().getLast();
        if (actor.equals(owner)) throw forbidden();
        permissions.lockAccount(actor);
        var roles =
                db.queryForList(
                        """
DELETE FROM page_invites WHERE id=? AND email=? AND owner_id=? AND page_id=? AND expires_at>clock_timestamp() RETURNING role
""",
                        String.class,
                        invite,
                        address,
                        owner,
                        id);
        if (roles.isEmpty()) throw missing();
        if (db.update(
                        """
INSERT INTO page_library(account_id,owner_id,page_id,member_role) VALUES(?,?,?,?)
ON CONFLICT(account_id,page_id) DO NOTHING
""",
                        actor,
                        owner,
                        id,
                        roles.getFirst())
                != 1) throw stale();
        members.advance(owner, id);
    }

    @PutMapping("/me/pages/{id}/link")
    Secret generate(
            @AuthenticationPrincipal OAuth2AuthenticatedPrincipal user,
            @PathVariable("id") UUID id,
            @RequestBody LinkRequest request) {
        UUID actor = owner(user, id);
        check(request.role());
        if (request.days() == null || request.days() < 1 || request.days() > 30)
            throw invalid("Choose 1 to 30 days.");
        String raw = Authenticator.encode(Authenticator.random(32));
        db.update(
                """
INSERT INTO page_links(owner_id,page_id,digest,role,expires_at) VALUES(?,?,?,?,now()+make_interval(days=>?))
ON CONFLICT(owner_id,page_id) DO UPDATE SET digest=excluded.digest,role=excluded.role,expires_at=excluded.expires_at
""",
                actor,
                id,
                Authenticator.digest(raw),
                request.role().name(),
                request.days());
        return new Secret(raw);
    }

    @DeleteMapping("/me/pages/{id}/link")
    void revoke(
            @AuthenticationPrincipal OAuth2AuthenticatedPrincipal user,
            @PathVariable("id") UUID id) {
        UUID actor = owner(user, id);
        db.update("DELETE FROM page_links WHERE owner_id=? AND page_id=?", actor, id);
    }

    /** The token is carried in a header, outside URL paths, query strings and access logs. */
    @PostMapping("/shared")
    ResponseEntity<Snapshot> resolve(
            @AuthenticationPrincipal OAuth2AuthenticatedPrincipal user,
            @RequestHeader(value = "X-QuestBook-Version", required = false) String known,
            @RequestHeader("X-Page-Link") String token) {
        var link = permissions.link(token);
        UUID actor = UUID.fromString(user.getName());
        if (pages.unchanged(link.owner(), link.id(), actor, link.role(), known))
            return ResponseEntity.noContent().build();
        return ResponseEntity.ok(pages.linked(link, actor));
    }
}
