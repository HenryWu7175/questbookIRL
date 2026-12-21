package irlquestbook.backend;

import static irlquestbook.backend.ApiErrors.*;
import static irlquestbook.backend.PagePermissions.forbidden;

import irlquestbook.shared.CloudPage.*;
import irlquestbook.shared.PageAccess.Role;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.OAuth2AuthenticatedPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** Existing members can be managed by ID. New members must accept an invitation first. */
@RestController
@RequestMapping("/api/v1/me/pages/{id}")
@Transactional
class PageMembershipController {
    private final JdbcTemplate db;
    private final PagePermissions permissions;

    PageMembershipController(JdbcTemplate db, PagePermissions permissions) {
        this.db = db;
        this.permissions = permissions;
    }

    private UUID actor(OAuth2AuthenticatedPrincipal user) {
        return UUID.fromString(user.getName());
    }

    /** Read only public display names. Email addresses and login identities stay private. */
    @GetMapping("/members")
    List<Member> members(
            @AuthenticationPrincipal OAuth2AuthenticatedPrincipal user,
            @PathVariable("id") UUID id) {
        UUID owner = actor(user);
        permissions.require(owner, id).requireOwner();
        return db.query(
                """
                SELECT account_id,coalesce(display_name,'Member'),role FROM page_access
                JOIN accounts ON accounts.id=account_id WHERE owner_id=? AND page_id=?
                ORDER BY account_id=owner_id DESC,account_id
                """,
                (r, n) ->
                        new Member(
                                r.getObject(1, UUID.class),
                                r.getString(2),
                                Role.valueOf(r.getString(3))),
                owner,
                id);
    }

    /** Pinning and sorting never change other users' lists or create graph conflicts. */
    @PutMapping("/sidebar")
    Sidebar sidebar(
            @AuthenticationPrincipal OAuth2AuthenticatedPrincipal user,
            @PathVariable("id") UUID id,
            @RequestBody Sidebar value) {
        UUID account = actor(user);
        var access = permissions.require(account, id);
        if (value.pinned() == null || value.position() == null || value.position() < 0)
            throw invalid("Provide a pin state and nonnegative sidebar position.");
        db.update(
                "UPDATE page_library SET pinned=?,position=? WHERE account_id=? AND owner_id=? AND"
                        + " page_id=?",
                value.pinned(),
                value.position(),
                account,
                access.owner(),
                id);
        return value;
    }

    @PutMapping("/members/{member}")
    void grant(
            @AuthenticationPrincipal OAuth2AuthenticatedPrincipal user,
            @PathVariable("id") UUID id,
            @PathVariable("member") UUID member,
            @RequestBody Grant grant) {
        UUID owner = actor(user);
        var access = permissions.require(owner, id);
        access.requireOwner();
        if (owner.equals(member) || grant.role() == null || grant.role() == Role.OWNER)
            throw invalid("Use ownership transfer to change the owner.");
        PageValidation.revision(grant.expectedRevision(), access.revision());
        permissions.lockAccount(member);
        var current =
                db.queryForList(
                        "SELECT role FROM page_access WHERE account_id=? AND owner_id=? AND"
                                + " page_id=?",
                        String.class,
                        member,
                        owner,
                        id);
        if (current.isEmpty()) throw missing();
        Role previous = Role.valueOf(current.getFirst());
        if (previous == grant.role()) return;
        db.update(
                "UPDATE page_library SET member_role=? WHERE account_id=? AND owner_id=? AND"
                        + " page_id=?",
                grant.role().name(),
                member,
                owner,
                id);
        // The demotion trigger also clears assignments and advances the revision.
        if (previous == Role.EDITOR) return;
        advance(owner, id);
    }

    /** Members can leave voluntarily. Only the owner can remove another member. */
    @DeleteMapping("/members/{member}")
    void remove(
            @AuthenticationPrincipal OAuth2AuthenticatedPrincipal user,
            @PathVariable("id") UUID id,
            @PathVariable("member") UUID member,
            @RequestParam("revision") Long revision) {
        UUID account = actor(user);
        var access = permissions.require(account, id);
        if (!account.equals(member)) access.requireOwner();
        if (member.equals(access.owner())) throw forbidden();
        PageValidation.revision(revision, access.revision());
        if (db.update(
                        "DELETE FROM page_library WHERE owner_id=? AND page_id=? AND account_id=?",
                        access.owner(),
                        id,
                        member)
                != 1) throw missing();
    }

    /** A single owner update cascades to the library. The outgoing owner remains an editor. */
    @PutMapping("/owner")
    void transfer(
            @AuthenticationPrincipal OAuth2AuthenticatedPrincipal user,
            @PathVariable("id") UUID id,
            @RequestBody Transfer request) {
        UUID owner = actor(user);
        var access = permissions.require(owner, id);
        access.requireOwner();
        PageValidation.revision(request.expectedRevision(), access.revision());
        UUID next = request.accountId();
        if (next == null || owner.equals(next)) throw invalid("Choose an existing member.");
        permissions.lockAccount(next);
        if (db.update(
                        """
UPDATE page_library SET member_role='EDITOR' WHERE account_id=? AND owner_id=? AND page_id=?
""",
                        next,
                        owner,
                        id)
                != 1) throw missing();
        permissions.checkCapacity(next);
        // A new owner should never inherit unknown public links or pending invitations.
        db.update("DELETE FROM page_links WHERE owner_id=? AND page_id=?", owner, id);
        db.update("DELETE FROM page_invites WHERE owner_id=? AND page_id=?", owner, id);
        db.update(
                "UPDATE owned_pages SET owner_id=? WHERE owner_id=? AND page_id=?",
                next,
                owner,
                id);
        advance(next, id);
    }

    @DeleteMapping
    void delete(
            @AuthenticationPrincipal OAuth2AuthenticatedPrincipal user,
            @PathVariable("id") UUID id,
            @RequestParam("revision") Long revision) {
        UUID owner = actor(user);
        var access = permissions.require(owner, id);
        access.requireOwner();
        PageValidation.revision(revision, access.revision());
        db.update("DELETE FROM owned_pages WHERE owner_id=? AND page_id=?", owner, id);
    }

    void advance(UUID owner, UUID id) {
        db.update(
                """
                UPDATE owned_pages SET revision=revision+1,updated_at=now(),
                   entity_revisions=entity_revisions || jsonb_build_object(page_id::text,revision+1)
                WHERE owner_id=? AND page_id=?
                """,
                owner,
                id);
    }
}
