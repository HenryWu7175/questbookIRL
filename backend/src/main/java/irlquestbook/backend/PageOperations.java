package irlquestbook.backend;

import static irlquestbook.backend.ApiErrors.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import irlquestbook.shared.CloudPage;
import irlquestbook.shared.CloudPage.*;
import irlquestbook.shared.PageDelta;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.*;

/** Durable command receipts and server-derived undo data, accessed under the owning page lock. */
@Service
final class PageOperations {
    private static final int WINDOW = 100;
    private final JdbcTemplate db;
    private final ObjectMapper json;

    PageOperations(JdbcTemplate db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    record Inverse(PageDelta edit, Command progress) {}

    /** A retry returns current personalized state, never cached data from a former role. */
    boolean replay(UUID owner, UUID page, UUID actor, Operation op, String digest) {
        return db.query(
                """
                SELECT actor_id,request_digest FROM page_operations
                WHERE owner_id=? AND page_id=? AND operation_id=?
                """,
                rs -> {
                    if (!rs.next()) return false;
                    if (!actor.equals(rs.getObject(1, UUID.class))
                            || !digest.equals(rs.getString(2))) throw stale();
                    return true;
                },
                owner,
                page,
                op.id());
    }

    /** An inverse can itself be reversed once. Replaying a previous inverse cannot fork history. */
    Inverse inverse(UUID owner, UUID page, UUID actor, UUID target, long revision)
            throws IOException {
        record Stored(long revision, String json) {}
        var row =
                db
                        .query(
                                """
SELECT revision,inverse FROM page_operations o
WHERE owner_id=? AND page_id=? AND actor_id=? AND operation_id=?
AND inverse IS NOT NULL AND revision>?
AND NOT EXISTS(SELECT 1 FROM page_operations i WHERE i.owner_id=o.owner_id
  AND i.page_id=o.page_id AND i.inverse_of=o.operation_id)
""",
                                (rs, n) -> new Stored(rs.getLong(1), rs.getString(2)),
                                owner,
                                page,
                                actor,
                                target,
                                revision - WINDOW)
                        .stream()
                        .findFirst()
                        .orElseThrow(ApiErrors::stale);
        var inverse = json.readValue(row.json(), Inverse.class);
        var cmd = inverse.progress();
        if (cmd == null) return inverse;
        // Never undo somebody else's subsequent progress, even if it looks identical again.
        if (Boolean.TRUE.equals(
                db.queryForObject(
                        """
SELECT EXISTS(SELECT 1 FROM page_activity WHERE owner_id=? AND page_id=? AND quest_id=?
 AND revision>? AND actor_id IS DISTINCT FROM ? AND action NOT IN ('ASSIGN','UNASSIGN'))
""",
                        Boolean.class,
                        owner,
                        page,
                        cmd.questId(),
                        row.revision(),
                        actor))) throw stale();
        return new Inverse(
                null, new Command(revision, cmd.questId(), cmd.action(), cmd.targetId()));
    }

    /** Claiming XP is irreversible. All other inverses go through normal progress validation. */
    private Inverse reverse(Command cmd) {
        var action =
                switch (cmd.action()) {
                    case COMPLETE -> Action.REOPEN;
                    case REOPEN -> Action.COMPLETE;
                    case CHECK -> Action.UNCHECK;
                    case UNCHECK -> Action.CHECK;
                    case CLAIM, CLAIM_ALL -> null;
                };
        return action == null
                ? null
                : new Inverse(
                        null,
                        new Command(cmd.expectedRevision(), cmd.questId(), action, cmd.targetId()));
    }

    void record(
            UUID owner,
            UUID actor,
            Operation op,
            String digest,
            Snapshot prior,
            CloudPage next,
            Command progress)
            throws IOException {
        long revision = prior.revision() + 1;
        UUID page = next.id();
        var inverse =
                progress == null
                        ? new Inverse(PageDelta.between(next, prior.page()), null)
                        : reverse(progress);
        String action =
                op.inverseOf() != null
                        ? "INVERSE"
                        : progress == null ? "EDIT" : progress.action().name();
        db.update(
                """
INSERT INTO page_operations(owner_id,page_id,revision,operation_id,actor_id,request_digest,action,inverse_of,inverse)
VALUES (?,?,?,?,?,?,?,?,?::jsonb)
""",
                owner,
                page,
                revision,
                op.id(),
                actor,
                digest,
                action,
                op.inverseOf(),
                inverse == null ? null : json.writeValueAsString(inverse));
        db.update(
                """
UPDATE page_operations SET inverse=NULL WHERE owner_id=? AND page_id=? AND revision<=? AND inverse IS NOT NULL
""",
                owner,
                page,
                revision - WINDOW);
    }

    /** Feed entries are ordered. A gap requires using the included snapshot as a new baseline. */
    Changes changes(UUID owner, UUID actor, Snapshot current, long after) {
        var entries =
                db.query(
                        """
SELECT revision,CASE WHEN actor_id=? THEN operation_id END,action,occurred_at
FROM page_operations WHERE owner_id=? AND page_id=? AND revision>? ORDER BY revision
""",
                        (rs, n) ->
                                new Change(
                                        rs.getLong(1),
                                        rs.getObject(2, UUID.class),
                                        rs.getString(3),
                                        rs.getTimestamp(4).toInstant().toString()),
                        actor,
                        owner,
                        current.page().id(),
                        Math.max(after, current.revision() - WINDOW));
        return new Changes(current, entries, current.revision() - after != entries.size());
    }
}
