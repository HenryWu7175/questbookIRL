package irlquestbook.backend;

import static irlquestbook.backend.ApiErrors.*;
import static irlquestbook.shared.Discussion.*;

import irlquestbook.shared.PageAccess.Role;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.OAuth2AuthenticatedPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/**
 * Serialize discussion access with page transfers, role changes, link revocation and quest
 * deletion.
 */
@RestController
@RequestMapping("/api/v1/me/pages/{page}/comments")
@Transactional
class CommentController {
    private final JdbcTemplate db;
    private final PagePermissions permissions;

    CommentController(JdbcTemplate db, PagePermissions permissions) {
        this.db = db;
        this.permissions = permissions;
    }

    /** The unfiltered page timeline includes quest threads, including those of removed quests. */
    @GetMapping
    Batch list(
            @AuthenticationPrincipal OAuth2AuthenticatedPrincipal user,
            @PathVariable("page") UUID page,
            @RequestHeader(value = "X-Page-Link", required = false) String link,
            @RequestParam(value = "quest", required = false) UUID quest,
            @RequestParam(value = "before", required = false) Long before) {
        UUID actor = UUID.fromString(user.getName());
        var access = permissions.resolve(actor, page, link);
        var items =
                db.query(
                        """
SELECT c.id,c.ordinal,c.quest_id,coalesce(a.display_name,'Member'),c.body,c.created_at,
       c.author_id=?,r.comment_id IS NULL
FROM page_comments c JOIN accounts a ON a.id=c.author_id
LEFT JOIN comment_reads r ON r.comment_id=c.id AND r.account_id=?
WHERE c.owner_id=? AND c.page_id=? AND c.ordinal<? AND (?::uuid IS NULL OR c.quest_id=?)
ORDER BY c.ordinal DESC LIMIT ?
""",
                        (row, n) -> {
                            boolean mine = row.getBoolean(7);
                            return new Comment(
                                    row.getObject(1, UUID.class),
                                    row.getLong(2),
                                    row.getObject(3, UUID.class),
                                    row.getString(4),
                                    row.getString(5),
                                    row.getTimestamp(6).toInstant().toString(),
                                    mine,
                                    !mine && row.getBoolean(8),
                                    access.role() == Role.OWNER
                                            || mine && access.role().canComment());
                        },
                        actor,
                        actor,
                        access.owner(),
                        page,
                        before == null ? Long.MAX_VALUE : before,
                        quest,
                        quest,
                        BATCH_SIZE + 1);
        boolean more = items.size() > BATCH_SIZE;
        if (more) items.removeLast();
        return new Batch(items, more, access.role().canComment());
    }

    /** Identical retries are harmless. The client never chooses the author or timestamp. */
    @PostMapping
    void post(
            @AuthenticationPrincipal OAuth2AuthenticatedPrincipal user,
            @PathVariable("page") UUID page,
            @RequestHeader(value = "X-Page-Link", required = false) String link,
            @RequestBody Post post) {
        UUID actor = UUID.fromString(user.getName());
        var access = permissions.resolve(actor, page, link);
        if (!access.role().canComment()) throw PagePermissions.forbidden();
        var body = PageValidation.text(post.text(), MAX_LENGTH).strip();
        if (post.id() == null
                || body.isBlank()
                || body.codePoints()
                        .anyMatch(
                                c ->
                                        Character.isISOControl(c)
                                                && c != '\n'
                                                && c != '\r'
                                                && c != '\t'))
            throw invalid("Supply a comment ID and plain text.");
        if (post.questId() != null
                && !db.queryForObject(
                        """
SELECT EXISTS(SELECT 1 FROM owned_pages p, jsonb_array_elements(p.graph->'quests') q
 WHERE p.owner_id=? AND p.page_id=? AND q->>'id'=?)
""",
                        Boolean.class,
                        access.owner(),
                        page,
                        post.questId().toString())) throw missing();
        int added =
                db.update(
                        """
                        INSERT INTO page_comments(id,owner_id,page_id,quest_id,author_id,body)
                        VALUES (?,?,?,?,?,?) ON CONFLICT(id) DO NOTHING
                        """,
                        post.id(),
                        access.owner(),
                        page,
                        post.questId(),
                        actor,
                        body);
        if (added == 0
                && !db.queryForObject(
                        """
SELECT EXISTS(SELECT 1 FROM page_comments WHERE id=? AND owner_id=? AND page_id=?
    AND quest_id IS NOT DISTINCT FROM ?::uuid AND author_id=? AND body=?)
""",
                        Boolean.class,
                        post.id(),
                        access.owner(),
                        page,
                        post.questId(),
                        actor,
                        body)) throw stale();
    }

    /** Acknowledge only the visible batch. Never clear another reader's notifications. */
    @PostMapping("/read")
    void read(
            @AuthenticationPrincipal OAuth2AuthenticatedPrincipal user,
            @PathVariable("page") UUID page,
            @RequestHeader(value = "X-Page-Link", required = false) String link,
            @RequestBody Seen seen) {
        UUID actor = UUID.fromString(user.getName());
        var access = permissions.resolve(actor, page, link);
        if (seen.ids() == null
                || seen.ids().isEmpty()
                || seen.ids().size() > BATCH_SIZE
                || seen.ids().stream().anyMatch(Objects::isNull))
            throw invalid("Choose comments from one batch.");
        db.update(
                """
                INSERT INTO comment_reads(account_id,comment_id)
                SELECT ?,id FROM page_comments WHERE owner_id=? AND page_id=? AND author_id<>?
                AND id=ANY(?::uuid[]) ON CONFLICT DO NOTHING
                """,
                actor,
                access.owner(),
                page,
                actor,
                seen.ids().toArray(UUID[]::new));
    }

    /**
     * Authors may retract their posts while they can comment. Only the owner can moderate others.
     */
    @DeleteMapping("/{comment}")
    void remove(
            @AuthenticationPrincipal OAuth2AuthenticatedPrincipal user,
            @PathVariable("page") UUID page,
            @PathVariable("comment") UUID comment,
            @RequestHeader(value = "X-Page-Link", required = false) String link) {
        UUID actor = UUID.fromString(user.getName());
        var access = permissions.resolve(actor, page, link);
        if (!access.role().canComment()) throw PagePermissions.forbidden();
        int deleted =
                db.update(
                        "DELETE FROM page_comments WHERE owner_id=? AND page_id=? AND id=? AND"
                            + " (author_id=? OR ?)",
                        access.owner(),
                        page,
                        comment,
                        actor,
                        access.role() == Role.OWNER);
        if (deleted == 0) throw missing();
    }
}
