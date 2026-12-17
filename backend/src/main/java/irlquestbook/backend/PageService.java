package irlquestbook.backend;

import static irlquestbook.backend.ApiErrors.*;

import irlquestbook.shared.*;
import irlquestbook.shared.PageApi.*;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

import java.util.*;

/** Local single-owner sandbox. Page locks serialize graph changes, including the capacity check. */
@Service
@Profile("local")
class PageService {
    private static final PageAccess SANDBOX_OWNER =
            new PageAccess(
                    PageAccess.Scope.OWNED,
                    PageAccess.Role.OWNER,
                    PageAccess.Visibility.RESTRICTED);
    private static final RowMapper<Summary> PAGE =
            (rs, i) ->
                    new Summary(
                            rs.getObject("id", UUID.class),
                            rs.getString("name"),
                            rs.getLong("revision"));
    private static final RowMapper<Marker> MARKER =
            (rs, i) ->
                    new Marker(
                            rs.getObject("id", UUID.class),
                            rs.getString("name"),
                            rs.getString("description"),
                            rs.getDouble("x"),
                            rs.getDouble("y"),
                            rs.getLong("revision"));
    private final JdbcTemplate db;

    PageService(JdbcTemplate db) {
        this.db = db;
    }

    Summary create(CreatePage request) {
        return db.queryForObject(
                "INSERT INTO pages(id,name) VALUES (?,?) RETURNING id,name,revision",
                PAGE,
                UUID.randomUUID(),
                PageValidation.name(request.name()));
    }

    List<Summary> list() {
        return db.query("SELECT id,name,revision FROM pages ORDER BY created_at,id", PAGE);
    }

    private Summary find(UUID page, boolean lock) {
        String sql = "SELECT id,name,revision FROM pages WHERE id=?" + (lock ? " FOR UPDATE" : "");
        return db.query(sql, PAGE, page).stream().findFirst().orElseThrow(ApiErrors::missing);
    }

    /** One snapshot prevents a page revision and its markers coming from different commits. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Snapshot read(UUID page) {
        Summary summary = find(page, false);
        return new Snapshot(
                summary,
                db.query(
                        "SELECT * FROM quests WHERE page_id=? ORDER BY created_at,id",
                        MARKER,
                        page));
    }

    private void advance(UUID page) {
        db.update("UPDATE pages SET revision=revision+1 WHERE id=?", page);
    }

    @Transactional
    public Marker add(UUID page, CreateQuest request) {
        String name = PageValidation.name(request.name());
        String description =
                PageValidation.text(
                        Objects.requireNonNullElse(request.description(), ""),
                        Limits.MAX_DESCRIPTION);
        double x = PageValidation.coordinate(request.x()),
                y = PageValidation.coordinate(request.y());
        PageValidation.revision(request.expectedVersion(), find(page, true).revision());
        if (db.queryForObject("SELECT count(*) FROM quests WHERE page_id=?", Long.class, page)
                >= Limits.MAX_QUESTS)
            throw new Rejection(
                    HttpStatus.CONFLICT, "PAGE_FULL", "The page has reached its quest limit.");
        Marker marker =
                db.queryForObject(
                        "INSERT INTO quests(id,page_id,name,description,x,y) VALUES(?,?,?,?,?,?)"
                                + " RETURNING *",
                        MARKER,
                        UUID.randomUUID(),
                        page,
                        name,
                        description,
                        x,
                        y);
        advance(page);
        return marker;
    }

    /** Look up a receipt under the same lock as the write, before evaluating a stale retry. */
    @Transactional
    public MoveResult move(UUID page, UUID quest, MoveQuestCommand command) {
        if (!page.equals(command.pageId()) || !quest.equals(command.questId()))
            throw invalid("The path and command IDs must match.");
        find(page, true);
        Marker current =
                db
                        .query("SELECT * FROM quests WHERE page_id=? AND id=?", MARKER, page, quest)
                        .stream()
                        .findFirst()
                        .orElseThrow(ApiErrors::missing);
        var decision =
                MovePolicy.check(command, SANDBOX_OWNER, page, current.id(), current.revision());
        if (decision == MovePolicy.Decision.FORBIDDEN) throw missing();
        var prior =
                db.query(
                        "SELECT expected_version,x,y FROM move_receipts WHERE quest_id=? AND"
                                + " operation_id=?",
                        (rs, i) ->
                                new MoveQuestCommand(
                                        command.operationId(),
                                        page,
                                        quest,
                                        rs.getLong(1),
                                        rs.getDouble(2),
                                        rs.getDouble(3)),
                        quest,
                        command.operationId());
        MoveResult result =
                new MoveResult(command.operationId(), quest, command.expectedVersion() + 1);
        if (!prior.isEmpty()) {
            if (!prior.getFirst().equals(command))
                throw new Rejection(
                        HttpStatus.CONFLICT,
                        "OPERATION_REUSED",
                        "This operation ID already identifies a different move.");
            return result;
        }
        if (decision == MovePolicy.Decision.STALE) throw stale();
        int updated =
                db.update(
                        "UPDATE quests SET x=?,y=?,revision=revision+1 WHERE page_id=? AND id=? AND"
                                + " revision=?",
                        command.x(),
                        command.y(),
                        page,
                        quest,
                        command.expectedVersion());
        if (updated != 1) throw stale();
        db.update(
                "INSERT INTO move_receipts(quest_id,operation_id,expected_version,x,y) VALUES"
                        + " (?,?,?,?,?)",
                quest,
                command.operationId(),
                command.expectedVersion(),
                command.x(),
                command.y());
        advance(page);
        return result;
    }
}
