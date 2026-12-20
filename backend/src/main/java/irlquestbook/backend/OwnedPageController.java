package irlquestbook.backend;

import static irlquestbook.backend.ApiErrors.*;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import irlquestbook.shared.CloudPage;
import irlquestbook.shared.CloudPage.*;
import irlquestbook.shared.Limits;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.OAuth2AuthenticatedPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.io.*;
import java.util.*;

/**
 * Private, versioned cloud pages. The caller's verified session supplies the owner for every query.
 */
@RestController
@RequestMapping("/api/v1/me/pages")
class OwnedPageController {
    private final JdbcTemplate db;
    private final ObjectMapper json;

    OwnedPageController(JdbcTemplate db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    @GetMapping
    List<Summary> list(@AuthenticationPrincipal OAuth2AuthenticatedPrincipal user) {
        return db.query(
                """
                SELECT page_id,graph->>'name',revision,jsonb_array_length(graph->'quests')
                FROM owned_pages WHERE owner_id=? ORDER BY updated_at DESC,page_id
                """,
                (row, n) ->
                        new Summary(
                                row.getObject(1, UUID.class),
                                row.getString(2),
                                row.getLong(3),
                                row.getInt(4)),
                UUID.fromString(user.getName()));
    }

    @GetMapping("/{id}")
    Snapshot read(
            @AuthenticationPrincipal OAuth2AuthenticatedPrincipal user,
            @PathVariable("id") UUID id) {
        return find(UUID.fromString(user.getName()), id).orElseThrow(ApiErrors::missing);
    }

    private Optional<Snapshot> find(UUID owner, UUID id) {
        return db
                .query(
                        """
SELECT revision,entity_revisions,graph FROM owned_pages WHERE owner_id=? AND page_id=?
""",
                        (row, n) -> {
                            try {
                                return new Snapshot(
                                        row.getLong(1),
                                        json.readValue(
                                                row.getString(2),
                                                new TypeReference<Map<UUID, Long>>() {}),
                                        json.readValue(row.getString(3), CloudPage.class));
                            } catch (JsonProcessingException corrupt) {
                                throw new IllegalStateException("Unreadable cloud page", corrupt);
                            }
                        },
                        owner,
                        id)
                .stream()
                .findFirst();
    }

    /** Bound chunked and fixed-size uploads alike, before materializing the graph. */
    private Write parse(HttpServletRequest request) throws IOException {
        byte[] bytes = request.getInputStream().readNBytes(Limits.MAX_BYTES + 1);
        if (bytes.length > Limits.MAX_BYTES)
            throw new Rejection(
                    HttpStatus.PAYLOAD_TOO_LARGE,
                    "PAGE_TOO_LARGE",
                    "Cloud pages are limited to 5 MB.");
        try {
            return json.readValue(bytes, Write.class);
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
        Write write = parse(request);
        if (write == null
                || write.page() == null
                || !id.equals(write.page().id())
                || write.expectedRevision() == null
                || write.expectedRevision() < 0)
            throw invalid("Supply a matching page ID and expected revision.");
        UUID owner = UUID.fromString(user.getName());
        Map<UUID, Object> entities = CloudGraph.index(write.page(), owner);
        // Serialize creates as well as updates, so simultaneous uploads cannot race the page cap.
        if (db.queryForList("SELECT id FROM accounts WHERE id=? FOR UPDATE", UUID.class, owner)
                .isEmpty()) throw missing();
        Snapshot prior = find(owner, id).orElse(null);
        long actual = prior == null ? 0 : prior.revision();
        if (prior != null
                && prior.page().equals(write.page())
                && (write.expectedRevision() == actual || write.expectedRevision() == actual - 1))
            return prior;
        PageValidation.revision(write.expectedRevision(), actual);
        if (prior == null
                && db.queryForObject(
                                "SELECT count(*) FROM owned_pages WHERE owner_id=?",
                                Integer.class,
                                owner)
                        >= Limits.MAX_PAGES)
            throw invalid("This account has reached its cloud page limit.");
        var versions = CloudGraph.versions(owner, prior, entities, actual + 1);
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
        return new Snapshot(actual + 1, versions, write.page());
    }
}
