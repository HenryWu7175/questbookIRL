package irlquestbook.backend;

import static irlquestbook.backend.ApiErrors.*;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import irlquestbook.shared.CloudPage;
import irlquestbook.shared.CloudPage.*;
import irlquestbook.shared.Limits;
import irlquestbook.shared.PageAccess.Role;
import irlquestbook.shared.PageDelta;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.OAuth2AuthenticatedPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.io.*;
import java.util.*;

/** Versioned cloud pages scoped to the caller's library and server-side permissions. */
@RestController
@RequestMapping("/api/v1/me/pages")
class OwnedPageController {
    private final JdbcTemplate db;
    private final ObjectMapper json;

    private final PagePermissions permissions;
    private final CloudProgress progress;
    private final PageOperations operations;

    OwnedPageController(
            JdbcTemplate db,
            ObjectMapper json,
            PagePermissions permissions,
            CloudProgress progress,
            PageOperations operations) {
        this.operations = operations;
        this.progress = progress;
        this.permissions = permissions;
        this.db = db;
        this.json = json;
    }

    @GetMapping
    List<Summary> list(@AuthenticationPrincipal OAuth2AuthenticatedPrincipal user) {
        return db.query(
                """
SELECT page_id,graph->>'name',revision,jsonb_array_length(graph->'quests'),role,pinned,position,unread_comments(owner_id,page_id,account_id)
FROM owned_pages JOIN page_access USING(owner_id,page_id) WHERE account_id=?
ORDER BY pinned DESC,position,updated_at DESC,page_id
""",
                (row, n) ->
                        new Summary(
                                row.getObject(1, UUID.class),
                                row.getString(2),
                                row.getLong(3),
                                row.getInt(4),
                                Role.valueOf(row.getString(5)),
                                row.getBoolean(6),
                                row.getInt(7),
                                row.getInt(8)),
                UUID.fromString(user.getName()));
    }

    @GetMapping("/{id}")
    @Transactional(
            readOnly = true,
            isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    ResponseEntity<Snapshot> read(
            @AuthenticationPrincipal OAuth2AuthenticatedPrincipal user,
            @RequestHeader(value = "X-QuestBook-Version", required = false) String known,
            @PathVariable("id") UUID id) {
        UUID actor = UUID.fromString(user.getName());
        if (unchanged(actor, id, actor, null, known)) return ResponseEntity.noContent().build();
        return ResponseEntity.ok(find(actor, id, true).orElseThrow(ApiErrors::missing));
    }

    /** A poll must still resolve current access before skipping the potentially large graph. */
    boolean unchanged(UUID library, UUID id, UUID actor, Role linkRole, String known) {
        if (known == null) return false;
        String current =
                db
                        .query(
                                """
SELECT revision,role,coalesce((SELECT cloud_xp FROM accounts WHERE id=?),0),unread_comments(owner_id,page_id,?)
FROM owned_pages JOIN page_access USING(owner_id,page_id) WHERE account_id=? AND page_id=?
""",
                                (row, n) ->
                                        row.getLong(1)
                                                + ":"
                                                + row.getLong(3)
                                                + ":"
                                                + (linkRole == null
                                                        ? row.getString(2)
                                                        : linkRole.name())
                                                + (known.chars().filter(c -> c == ':').count() == 3
                                                        ? ":" + row.getInt(4)
                                                        : ""),
                                actor,
                                actor,
                                library,
                                id)
                        .stream()
                        .findFirst()
                        .orElseThrow(ApiErrors::missing);
        return known.equals(current);
    }

    private Optional<Snapshot> find(UUID actor, UUID id) {
        return find(actor, id, false);
    }

    private Optional<Snapshot> find(UUID actor, UUID id, boolean personalized) {
        return db
                .query(
                        """
SELECT revision,entity_revisions,graph,role,owner_id FROM owned_pages JOIN page_access USING(owner_id,page_id)
WHERE account_id=? AND page_id=?
""",
                        (row, n) -> {
                            try {
                                return new Snapshot(
                                        row.getLong(1),
                                        json.readValue(
                                                row.getString(2),
                                                new TypeReference<Map<UUID, Long>>() {}),
                                        json.readValue(row.getString(3), CloudPage.class),
                                        Role.valueOf(row.getString(4)),
                                        personalized
                                                ? progress.view(
                                                        row.getObject(5, UUID.class),
                                                        id,
                                                        actor,
                                                        true)
                                                : null);
                            } catch (JsonProcessingException corrupt) {
                                throw new IllegalStateException("Unreadable cloud page", corrupt);
                            }
                        },
                        actor,
                        id)
                .stream()
                .findFirst();
    }

    /** Link users never receive account IDs. Preserve member assignments across linked edits. */
    private CloudPage assignments(CloudPage page, Map<UUID, UUID> assigned) {
        return new CloudPage(
                page.id(),
                page.name(),
                page.quests().stream()
                        .map(
                                q ->
                                        new Node(
                                                q.id(),
                                                q.name(),
                                                q.description(),
                                                q.x(),
                                                q.y(),
                                                q.manual(),
                                                q.prerequisites(),
                                                q.tasks(),
                                                q.rewards(),
                                                assigned.get(q.id())))
                        .toList());
    }

    Snapshot linked(PagePermissions.LinkAccess link, UUID actor) {
        var saved = find(link.owner(), link.id()).orElseThrow(ApiErrors::missing);
        return new Snapshot(
                saved.revision(),
                saved.entityRevisions(),
                assignments(saved.page(), Map.of()),
                link.role(),
                progress.view(link.owner(), link.id(), actor, false));
    }

    /** Bound chunked and fixed-size uploads alike, before materializing the graph. */
    private <T> T parse(HttpServletRequest request, Class<T> type) throws IOException {
        byte[] bytes = request.getInputStream().readNBytes(Limits.MAX_BYTES + 1);
        if (bytes.length > Limits.MAX_BYTES)
            throw new Rejection(
                    HttpStatus.PAYLOAD_TOO_LARGE,
                    "PAGE_TOO_LARGE",
                    "Cloud pages are limited to 5 MB.");
        try {
            return json.readValue(bytes, type);
        } catch (JsonProcessingException error) {
            throw invalid("Invalid cloud page document.");
        }
    }

    @PutMapping(value = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Transactional(rollbackFor = IOException.class)
    Snapshot put(
            @AuthenticationPrincipal OAuth2AuthenticatedPrincipal user,
            @PathVariable("id") UUID id,
            HttpServletRequest request)
            throws IOException {
        Write write = parse(request, Write.class);
        if (write == null
                || write.page() == null
                || !id.equals(write.page().id())
                || write.expectedRevision() == null
                || write.expectedRevision() < 0)
            throw invalid("Supply a matching page ID and expected revision.");
        UUID actor = UUID.fromString(user.getName());
        String token = request.getHeader("X-Page-Link");
        if (token != null) {
            var link = permissions.link(token);
            if (!id.equals(link.id())) throw missing();
            if (!link.role().canEdit() || write.expectedRevision() == 0)
                throw PagePermissions.forbidden();
            var prior = find(link.owner(), id).orElseThrow(ApiErrors::missing);
            var editors = permissions.editors(link.owner(), id);
            CloudGraph.index(write.page(), Set.of());
            Map<UUID, UUID> assigned = new HashMap<>();
            for (var q : prior.page().quests())
                if (q.assignedTo() != null) assigned.put(q.id(), q.assignedTo());
            var update = new Write(write.expectedRevision(), assignments(write.page(), assigned));
            persist(id, link.owner(), actor, editors, update, prior, false);
            return linked(link, actor);
        }
        var access = permissions.lock(actor, id).orElse(null);
        if (write.expectedRevision() == 0 && access == null) {
            // Only new uploads need an account lock. A concurrent grant may have populated
            // the library while this request waited, so resolve access again before inserting.
            permissions.lockAccount(actor);
            access = permissions.lock(actor, id).orElse(null);
        }
        if (access == null && write.expectedRevision() != 0) throw missing();
        if (access != null
                && (!access.role().canEdit()
                        || (write.expectedRevision() == 0 && access.role() != Role.OWNER)))
            throw PagePermissions.forbidden();
        UUID owner = access == null ? actor : access.owner();
        Set<UUID> editors = access == null ? Set.of(actor) : permissions.editors(owner, id);
        Snapshot prior = access == null ? null : find(actor, id).orElseThrow(ApiErrors::missing);
        persist(id, owner, actor, editors, write, prior, false);
        return find(actor, id, true).orElseThrow(ApiErrors::missing);
    }

    private Snapshot current(PagePermissions.Resolved access, UUID actor, UUID id) {
        return access.link() == null
                ? find(actor, id, true).orElseThrow(ApiErrors::missing)
                : linked(access.link(), actor);
    }

    @GetMapping("/{id}/changes")
    @Transactional
    ResponseEntity<Changes> changes(
            @AuthenticationPrincipal OAuth2AuthenticatedPrincipal user,
            @PathVariable("id") UUID id,
            @RequestParam("after") long after,
            @RequestHeader(value = "X-Page-Link", required = false) String token,
            @RequestHeader(value = "X-QuestBook-Version", required = false) String known) {
        if (after < 0) throw invalid("Supply a nonnegative revision.");
        UUID actor = UUID.fromString(user.getName());
        var access = permissions.resolve(actor, id, token);
        if (known != null
                && known.startsWith(after + ":")
                && unchanged(access.owner(), id, actor, access.role(), known))
            return ResponseEntity.noContent().build();
        return ResponseEntity.ok(
                operations.changes(access.owner(), actor, current(access, actor, id), after));
    }

    /** Legacy progress clients retain strict revision checks and generate a feed gap. */
    @PostMapping("/{id}/progress")
    @Transactional(rollbackFor = IOException.class)
    Snapshot progress(
            @AuthenticationPrincipal OAuth2AuthenticatedPrincipal user,
            @PathVariable("id") UUID id,
            @RequestHeader(value = "X-Page-Link", required = false) String token,
            @RequestBody Command command)
            throws IOException {
        UUID actor = UUID.fromString(user.getName());
        var access = permissions.resolve(actor, id, token);
        if (!access.role().canEdit()) throw PagePermissions.forbidden();
        var prior = find(access.owner(), id).orElseThrow(ApiErrors::missing);
        var next = progress.apply(access.owner(), actor, prior, command);
        persist(
                id,
                access.owner(),
                actor,
                permissions.editors(access.owner(), id),
                new Write(prior.revision(), next),
                prior,
                true);
        return current(access, actor, id);
    }

    /** Commit one command and its receipt atomically. Only the server constructs inverse edits. */
    @PostMapping(value = "/{id}/operations", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Transactional(rollbackFor = IOException.class)
    Snapshot operate(
            @AuthenticationPrincipal OAuth2AuthenticatedPrincipal user,
            @PathVariable("id") UUID id,
            HttpServletRequest request)
            throws IOException {
        var op = parse(request, Operation.class);
        if (op == null
                || op.id() == null
                || op.expectedRevision() == null
                || op.expectedRevision() < 1
                || (op.page() == null ? 0 : 1)
                                + (op.progress() == null ? 0 : 1)
                                + (op.inverseOf() == null ? 0 : 1)
                        != 1) throw invalid("Supply one operation, ID and revision.");
        UUID actor = UUID.fromString(user.getName());
        var access = permissions.resolve(actor, id, request.getHeader("X-Page-Link"));
        if (!access.role().canEdit()) throw PagePermissions.forbidden();
        UUID owner = access.owner();
        String digest = Authenticator.digest(json.writeValueAsString(op));
        if (operations.replay(owner, id, actor, op, digest)) return current(access, actor, id);
        var prior = find(owner, id).orElseThrow(ApiErrors::missing);
        PageValidation.revision(op.expectedRevision(), prior.revision());
        var next = op.page();
        var command = op.progress();
        if (op.inverseOf() != null) {
            var inverse = operations.inverse(owner, id, actor, op.inverseOf(), prior.revision());
            command = inverse.progress();
            if (inverse.edit() != null) {
                try {
                    next = inverse.edit().apply(prior.page());
                } catch (PageDelta.Conflict conflict) {
                    throw stale();
                }
            }
        }
        if (command != null) next = progress.apply(owner, actor, prior, command);
        if (!id.equals(next.id())) throw invalid("Page ID mismatch.");
        if (access.link() != null && command == null) {
            if (op.page() != null) CloudGraph.index(next, Set.of());
            var assigned = new HashMap<UUID, UUID>();
            for (var q : prior.page().quests())
                if (q.assignedTo() != null) assigned.put(q.id(), q.assignedTo());
            next = assignments(next, assigned);
        }
        if (prior.page().equals(next)) throw stale();
        persist(
                id,
                owner,
                actor,
                permissions.editors(owner, id),
                new Write(prior.revision(), next),
                prior,
                command != null);
        operations.record(owner, actor, op, digest, prior, next, command);
        return current(access, actor, id);
    }

    private void persist(
            UUID id,
            UUID owner,
            UUID actor,
            Set<UUID> editors,
            Write write,
            Snapshot prior,
            boolean progressAction)
            throws IOException {
        Map<UUID, Object> entities = CloudGraph.index(write.page(), editors);
        long actual = prior == null ? 0 : prior.revision();
        if (prior != null
                && prior.page().equals(write.page())
                && (write.expectedRevision() == actual || write.expectedRevision() == actual - 1))
            return;
        PageValidation.revision(write.expectedRevision(), actual);
        if (prior == null) permissions.checkCapacity(owner);
        var versions = CloudGraph.versions(editors, prior, entities, actual + 1);
        String graph = json.writeValueAsString(write.page()),
                revisions = json.writeValueAsString(versions);
        if (prior == null) {
            db.update(
                    "INSERT INTO owned_pages(owner_id,page_id,revision,graph,entity_revisions)"
                            + " VALUES(?,?,1,?::jsonb,?::jsonb)",
                    owner,
                    id,
                    graph,
                    revisions);
        } else if (db.update(
                        """
UPDATE owned_pages SET graph=?::jsonb,entity_revisions=?::jsonb,revision=revision+1,updated_at=now()
WHERE owner_id=? AND page_id=? AND revision=?
""",
                        graph,
                        revisions,
                        owner,
                        id,
                        actual)
                != 1) throw stale();
        if (!progressAction) progress.structure(owner, actor, prior, write.page(), actual + 1);
    }
}
