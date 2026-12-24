package irlquestbook.backend;

import static irlquestbook.backend.ApiErrors.*;

import irlquestbook.shared.Limits;
import irlquestbook.shared.PageAccess.Role;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Resolve an account's page namespace before any mutation. Always recheck the role after acquiring
 * the page lock, including on an otherwise idempotent retry.
 */
@Service
final class PagePermissions {
    record Access(UUID owner, Role role, long revision) {
        void requireOwner() {
            if (role != Role.OWNER) throw forbidden();
        }
    }

    private final JdbcTemplate db;

    PagePermissions(JdbcTemplate db) {
        this.db = db;
    }

    static Rejection forbidden() {
        return new Rejection(
                HttpStatus.FORBIDDEN,
                "PAGE_FORBIDDEN",
                "This action requires additional page permissions.");
    }

    /** Serialize changes to a person's library, including uploads and ownership limits. */
    void lockAccount(UUID account) {
        if (db.queryForList("SELECT id FROM accounts WHERE id=? FOR UPDATE", UUID.class, account)
                .isEmpty()) throw missing();
    }

    void checkCapacity(UUID account) {
        if (db.queryForObject(
                        "SELECT count(*) FROM owned_pages WHERE owner_id=?", Integer.class, account)
                >= Limits.MAX_PAGES)
            throw invalid("This account has reached its cloud page limit.");
    }

    Optional<Access> lock(UUID actor, UUID id) {
        var owners =
                db.queryForList(
                        """
SELECT p.owner_id FROM owned_pages p JOIN page_library l USING(owner_id,page_id)
WHERE l.account_id=? AND p.page_id=? FOR UPDATE OF p
""",
                        UUID.class,
                        actor,
                        id);
        if (owners.isEmpty()) return Optional.empty();
        return db
                .query(
                        """
SELECT a.owner_id,a.role,p.revision FROM page_access a JOIN owned_pages p USING(owner_id,page_id)
WHERE account_id=? AND page_id=? AND owner_id=?
""",
                        (r, n) ->
                                new Access(
                                        r.getObject(1, UUID.class),
                                        Role.valueOf(r.getString(2)),
                                        r.getLong(3)),
                        actor,
                        id,
                        owners.getFirst())
                .stream()
                .findFirst();
    }

    Access require(UUID actor, UUID id) {
        return lock(actor, id).orElseThrow(ApiErrors::missing);
    }

    /** Resolve both membership and link access under the same lock used by mutations. */
    record Resolved(UUID owner, Role role, PagePermissions.LinkAccess link) {}

    Resolved resolve(UUID actor, UUID id, String token) {
        if (token != null) {
            var link = link(token);
            if (!id.equals(link.id())) throw missing();
            return new Resolved(link.owner(), link.role(), link);
        }
        var member = require(actor, id);
        return new Resolved(member.owner(), member.role(), null);
    }

    record LinkAccess(UUID owner, UUID id, Role role) {}

    /** Lock first, then re-read in case revocation or regeneration won the race. */
    LinkAccess link(String token) {
        if (!token.matches("[A-Za-z0-9_-]{43}")) throw missing();
        String digest = Authenticator.digest(token);
        var locked =
                db.queryForList(
                        """
                        SELECT p.page_id FROM page_links JOIN owned_pages p USING(owner_id,page_id)
                        WHERE digest=? FOR UPDATE OF p
                        """,
                        UUID.class,
                        digest);
        if (locked.isEmpty()) throw missing();
        return db
                .query(
                        """
SELECT owner_id,page_id,role FROM page_links WHERE digest=? AND expires_at>clock_timestamp()
""",
                        (r, n) ->
                                new LinkAccess(
                                        r.getObject(1, UUID.class),
                                        r.getObject(2, UUID.class),
                                        Role.valueOf(r.getString(3))),
                        digest)
                .stream()
                .findFirst()
                .orElseThrow(ApiErrors::missing);
    }

    Set<UUID> editors(UUID owner, UUID id) {
        return new HashSet<>(
                db.queryForList(
                        """
SELECT account_id FROM page_access WHERE owner_id=? AND page_id=? AND role IN ('OWNER','EDITOR')
""",
                        UUID.class,
                        owner,
                        id));
    }
}
