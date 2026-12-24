package irlquestbook.backend;

import static org.junit.jupiter.api.Assertions.*;

import irlquestbook.shared.*;
import irlquestbook.shared.PageApi.*;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;

import java.util.*;
import java.util.concurrent.*;

/** Exercise the HTTP boundary, transaction isolation and upgrades against real PostgreSQL. */
@Testcontainers
@ActiveProfiles("local")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PageApiIT {
    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", postgres::getJdbcUrl);
        properties.add("spring.datasource.username", postgres::getUsername);
        properties.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate db;
    static final String ROOT = "/api/v1/pages";

    private Summary page() {
        var result = http.postForEntity(ROOT, new CreatePage("Study"), Summary.class);
        assertEquals(HttpStatus.CREATED, result.getStatusCode());
        return result.getBody();
    }

    private Marker quest(UUID page) {
        var result =
                http.postForEntity(
                        ROOT + "/" + page + "/quests",
                        new CreateQuest("Read", "", 12.0, -9.0, 0L),
                        Marker.class);
        assertEquals(HttpStatus.CREATED, result.getStatusCode());
        return result.getBody();
    }

    @Test
    void migrationPreservesIndependentPrivateCopiesOfOneSource() {
        var schema =
                Flyway.configure()
                        .dataSource(db.getDataSource())
                        .schemas("private_books")
                        .defaultSchema("private_books");
        schema.target("5").load().migrate();
        UUID page = UUID.randomUUID();
        for (String subject : List.of("first", "second")) {
            UUID account = UUID.randomUUID();
            db.update(
                    "INSERT INTO private_books.accounts(id,issuer,subject) VALUES(?,'fixture',?)",
                    account,
                    subject);
            db.update(
                    """
INSERT INTO private_books.owned_pages(owner_id,page_id,revision,graph,entity_revisions)
VALUES(?,?,7,jsonb_build_object('id',?::uuid,'name',?::text,'quests','[]'::jsonb),'{}')
""",
                    account,
                    page,
                    page,
                    subject);
        }
        assertEquals(5, schema.target("latest").load().migrate().migrationsExecuted);
        assertEquals(
                List.of("first", "second"),
                db.queryForList(
                        """
SELECT graph->>'name' FROM private_books.page_access JOIN private_books.owned_pages USING(owner_id,page_id)
WHERE page_id=? AND account_id=owner_id AND role='OWNER' AND revision=7 AND NOT pinned AND position=0 ORDER BY 1
""",
                        String.class,
                        page));
    }

    @Test
    void freshSchemaAndVersionOneUpgradePreserveExistingRows() {
        assertEquals("UP", http.getForObject("/api/v1/health", Map.class).get("status"));
        var config =
                Flyway.configure()
                        .dataSource(db.getDataSource())
                        .schemas("legacy")
                        .defaultSchema("legacy");
        config.target("1").load().migrate();
        UUID page = UUID.randomUUID(), q = UUID.randomUUID();
        db.update("INSERT INTO legacy.pages(id,name) VALUES (?,?)", page, "Existing");
        db.update(
                "INSERT INTO legacy.quests(id,page_id,name,x,y) VALUES(?,?,?,?,?)",
                q,
                page,
                "Old quest",
                2,
                8);
        var upgrade =
                Flyway.configure()
                        .dataSource(db.getDataSource())
                        .schemas("legacy")
                        .defaultSchema("legacy")
                        .load();
        assertEquals(9, upgrade.migrate().migrationsExecuted);
        assertEquals(0, upgrade.migrate().migrationsExecuted);
        assertEquals(
                "Old quest",
                db.queryForObject(
                        "SELECT name FROM legacy.quests WHERE id=? AND page_id=? AND revision=0",
                        String.class,
                        q,
                        page));
        assertEquals(
                0L,
                db.queryForObject(
                        "SELECT revision FROM legacy.pages WHERE id=?", Long.class, page));
    }

    @Test
    void capacityRejectionLeavesThePageAndRevisionIntact() {
        UUID page = page().id();
        db.update(
                "INSERT INTO quests(id,page_id,name,x,y) SELECT gen_random_uuid(),?,'Task',n,0 FROM"
                        + " generate_series(1,?) n",
                page,
                Limits.MAX_QUESTS - 1);
        quest(page);
        String path = ROOT + "/" + page;
        var result =
                http.postForEntity(
                        path + "/quests",
                        new CreateQuest("Overflow", "", 1.0, 1.0, 1L),
                        ErrorBody.class);
        assertEquals(HttpStatus.CONFLICT, result.getStatusCode());
        assertEquals("PAGE_FULL", result.getBody().code());
        var snapshot = http.getForObject(path, Snapshot.class);
        assertEquals(1, snapshot.page().revision());
        assertEquals(Limits.MAX_QUESTS, snapshot.quests().size());
    }

    @Test
    void invalidJsonAndMissingMoveCoordinatesNeverProduceWrites() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        for (String body :
                List.of("{", "{\"name\":\"one\",\"name\":\"two\"}", "{\"name\":\"one\"} {}")) {
            var response =
                    http.postForEntity(ROOT, new HttpEntity<>(body, headers), ErrorBody.class);
            assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
            assertEquals("INVALID_INPUT", response.getBody().code());
        }
        var page = page().id();
        var q = quest(page).id();
        var body =
                Map.of(
                        "pageId",
                        page,
                        "questId",
                        q,
                        "operationId",
                        UUID.randomUUID(),
                        "expectedVersion",
                        0,
                        "x",
                        12);
        var response =
                http.postForEntity(
                        ROOT + "/" + page + "/quests/" + q + "/moves", body, ErrorBody.class);
        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals(1L, http.getForObject(ROOT + "/" + page, Snapshot.class).page().revision());
    }

    @Test
    void validateNamesCoordinatesUnknownFieldsAndStalePageVersions() {
        for (String name : List.of(" ", "x".repeat(151))) {
            var invalid = http.postForEntity(ROOT, new CreatePage(name), ErrorBody.class);
            assertEquals(HttpStatus.BAD_REQUEST, invalid.getStatusCode());
            assertEquals("INVALID_INPUT", invalid.getBody().code());
        }
        UUID page = page().id();
        String path = ROOT + "/" + page + "/quests";
        assertEquals(
                HttpStatus.BAD_REQUEST,
                http.postForEntity(
                                path,
                                Map.of("name", "a", "y", 2, "expectedVersion", 0),
                                ErrorBody.class)
                        .getStatusCode());
        assertEquals(
                HttpStatus.BAD_REQUEST,
                http.postForEntity(
                                path,
                                Map.of(
                                        "name",
                                        "a",
                                        "x",
                                        1,
                                        "y",
                                        2,
                                        "expectedVersion",
                                        0,
                                        "role",
                                        "OWNER"),
                                ErrorBody.class)
                        .getStatusCode());
        assertEquals(
                HttpStatus.BAD_REQUEST,
                http.postForEntity(
                                path,
                                new CreateQuest("Read", "a".repeat(10001), 0.0, 0.0, 0L),
                                ErrorBody.class)
                        .getStatusCode());
        quest(page);
        assertEquals(
                HttpStatus.CONFLICT,
                http.postForEntity(path, new CreateQuest("Read", "", 1.0, 2.0, 0L), ErrorBody.class)
                        .getStatusCode());
        assertEquals(
                HttpStatus.NOT_FOUND,
                http.getForEntity(ROOT + "/" + UUID.randomUUID(), ErrorBody.class).getStatusCode());
        assertEquals(
                HttpStatus.BAD_REQUEST,
                http.getForEntity(ROOT + "/invalid", ErrorBody.class).getStatusCode());
    }

    @Test
    void racingMovesCommitOnceAndRetriesCannotOverwriteLaterEdits() throws Exception {
        UUID page = page().id(), quest = quest(page).id();
        String path = ROOT + "/" + page + "/quests/" + quest + "/moves";
        var a = new MoveQuestCommand(UUID.randomUUID(), page, quest, 0, 40, 60);
        var b = new MoveQuestCommand(UUID.randomUUID(), page, quest, 0, 20, 10);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var gate = new CyclicBarrier(2);
            var responses =
                    List.of(a, b).stream()
                            .map(
                                    cmd ->
                                            pool.submit(
                                                    () -> {
                                                        gate.await(5, TimeUnit.SECONDS);
                                                        return http.postForEntity(
                                                                        path, cmd, String.class)
                                                                .getStatusCode()
                                                                .value();
                                                    }))
                            .toList();
            int first = responses.getFirst().get(20, TimeUnit.SECONDS);
            assertEquals(
                    Set.of(200, 409), Set.of(first, responses.getLast().get(20, TimeUnit.SECONDS)));
            var winner = first == 200 ? a : b;
            var next = new MoveQuestCommand(UUID.randomUUID(), page, quest, 1, 85, 90);
            assertEquals(2L, http.postForObject(path, next, MoveResult.class).revision());
            assertEquals(1L, http.postForObject(path, winner, MoveResult.class).revision());
            var conflict = new MoveQuestCommand(winner.operationId(), page, quest, 0, 6, 7);
            assertEquals(
                    "OPERATION_REUSED", http.postForObject(path, conflict, ErrorBody.class).code());
            Snapshot current = http.getForObject(ROOT + "/" + page, Snapshot.class);
            assertEquals(3L, current.page().revision());
            assertEquals(2L, current.quests().getFirst().revision());
            assertEquals(85, current.quests().getFirst().x());
        }
    }
}
