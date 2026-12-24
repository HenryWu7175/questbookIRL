package irlquestbook.backend;

import static org.junit.jupiter.api.Assertions.*;

import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.*;

import irlquestbook.shared.CloudPage;
import irlquestbook.shared.CloudPage.*;
import irlquestbook.shared.Discussion;
import irlquestbook.shared.PageAccess.Role;
import irlquestbook.shared.Sharing.*;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.*;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.*;
import org.springframework.http.*;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

/** Run the HTTP security chain with ephemeral signing keys and a private PostgreSQL instance. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AccountIT {
    @Container
    static final PostgreSQLContainer<?> db = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry props) {
        props.add("QUESTBOOK_PROJECT_ID", () -> "test-project");
        props.add("QUESTBOOK_API_KEY", () -> "fixture");
        props.add("QUESTBOOK_TOTP_KEY", () -> Base64.getEncoder().encodeToString(new byte[32]));
        props.add("spring.datasource.url", db::getJdbcUrl);
        props.add("spring.datasource.username", db::getUsername);
        props.add("spring.datasource.password", db::getPassword);
    }

    @TestConfiguration
    static class Signing {
        @Bean
        com.nimbusds.jose.jwk.RSAKey key() throws Exception {
            return new RSAKeyGenerator(2048).keyID("test").generate();
        }

        @Bean
        @Primary
        JwtDecoder testDecoder(com.nimbusds.jose.jwk.RSAKey key) throws Exception {
            var decoder = NimbusJwtDecoder.withPublicKey(key.toRSAPublicKey()).build();
            decoder.setJwtValidator(IdentitySecurity.validator("test-project"));
            return decoder;
        }
    }

    @Autowired TestRestTemplate http;
    @Autowired com.nimbusds.jose.jwk.RSAKey key;

    private String token(String uid, String email, String audience, boolean verified, int seconds)
            throws Exception {
        return token(uid, email, audience, verified, seconds, "password");
    }

    private String token(
            String uid,
            String email,
            String audience,
            boolean verified,
            int seconds,
            String provider)
            throws Exception {
        var now = Instant.now();
        var claims =
                new JWTClaimsSet.Builder()
                        .subject(uid)
                        .issuer("https://securetoken.google.com/test-project")
                        .audience(audience)
                        .issueTime(Date.from(now.minusSeconds(120)))
                        .expirationTime(Date.from(now.plusSeconds(seconds)))
                        .claim("email", email)
                        .claim("email_verified", verified)
                        .claim("auth_time", now.minusSeconds(130).getEpochSecond())
                        .claim("firebase", Map.of("sign_in_provider", provider))
                        .build();
        var jwt =
                new SignedJWT(
                        new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test").build(), claims);
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    private ResponseEntity<Map> me(String token) {
        var headers = new HttpHeaders();
        if (token != null) headers.setBearerAuth(token);
        return http.exchange("/api/v1/me", HttpMethod.GET, new HttpEntity<>(headers), Map.class);
    }

    private ResponseEntity<Map> post(String path, String token, Map<String, ?> body) {
        var headers = new HttpHeaders();
        if (token != null) headers.setBearerAuth(token);
        return http.exchange(
                "/api/v1/" + path, HttpMethod.POST, new HttpEntity<>(body, headers), Map.class);
    }

    private final String verifier = Authenticator.encode(Authenticator.random(32));

    private Map<String, Object> attempt(String code, boolean setup) {
        return Map.of("enroll", setup, "code", code, "challenge", Authenticator.digest(verifier));
    }

    private String exchange(String code) {
        return (String)
                post(
                                "exchange",
                                null,
                                Map.of("code", code, "verifier", verifier, "device", "Windows"))
                        .getBody()
                        .get("token");
    }

    @org.springframework.test.context.bean.override.mockito.MockitoBean ProviderAccounts provider;
    private byte[] lastSeed;

    @Test
    void accountManagementRequiresSessionProofAndANewCode() throws Exception {
        for (String action : List.of("PASSWORD", "DELETE")) {
            String jwt = token(action, "test@example.org", "test-project", true, 300);
            String session = enroll(jwt);
            var change =
                    new HashMap<>(
                            attempt(
                                    Authenticator.code(
                                            lastSeed, Instant.now().getEpochSecond() / 30 + 1),
                                    false));
            change.put("action", action);
            change.put("proof", "invalid");
            assertEquals(
                    HttpStatus.UNAUTHORIZED, post("auth/confirm", jwt, change).getStatusCode());
            assertEquals(HttpStatus.OK, me(session).getStatusCode());
            var intent = post("me/intent/" + action, session, Map.of());
            change.put("proof", intent.getBody().get("proof"));
            assertEquals(action, post("auth/confirm", jwt, change).getBody().get("code"));
            assertEquals(HttpStatus.UNAUTHORIZED, me(session).getStatusCode());
            if (action.equals("DELETE"))
                org.mockito.Mockito.verify(provider)
                        .delete(org.mockito.Mockito.eq(jwt), org.mockito.Mockito.anyString());
        }
    }

    /**
     * Use the current interval so crossing a boundary in transit stays within the allowed skew.
     * Tests that need a second proof immediately use the next interval.
     */
    private String enroll(String jwt) {
        var start = post("auth/start", jwt, Map.of());
        assertEquals(HttpStatus.OK, start.getStatusCode());
        byte[] seed =
                new org.apache.commons.codec.binary.Base32()
                        .decode((String) start.getBody().get("key"));
        lastSeed = seed;
        String code = Authenticator.code(seed, Instant.now().getEpochSecond() / 30);
        var result = post("auth/confirm", jwt, attempt(code, true));
        assertEquals(HttpStatus.OK, result.getStatusCode());
        return exchange((String) result.getBody().get("code"));
    }

    @Test
    void websiteServesOnlyTheAccountPortal() throws Exception {
        String user = signedIn("desktop-only");
        for (var path : List.of("/share.html", "/share.js", "/share.css")) {
            assertEquals(401, http.getForEntity(path, String.class).getStatusCode().value());
            var headers = new HttpHeaders();
            headers.setBearerAuth(user);
            assertEquals(
                    403,
                    http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), String.class)
                            .getStatusCode()
                            .value());
        }
        for (var file : List.of("index.html", "portal.js", "portal.css")) {
            var result = http.getForEntity("/account/" + file, String.class);
            assertEquals(200, result.getStatusCode().value());
            assertFalse(result.getBody().contains("questbook-login"));
        }
    }

    @Test
    void bothFactorsAndSingleUseHandoffAreRequired() throws Exception {
        String jwt = token("one", "a@example.com", "test-project", true, 300);
        assertEquals(HttpStatus.UNAUTHORIZED, me(jwt).getStatusCode());
        var start = post("auth/start", jwt, Map.of()).getBody();
        assertTrue(start.get("qr").toString().startsWith("data:image/png;base64,"));
        byte[] seed =
                new org.apache.commons.codec.binary.Base32().decode((String) start.get("key"));
        assertEquals(
                HttpStatus.UNAUTHORIZED,
                post("auth/confirm", jwt, attempt("invalid", true)).getStatusCode());
        String first = Authenticator.code(seed, Instant.now().getEpochSecond() / 30);
        String code =
                (String) post("auth/confirm", jwt, attempt(first, true)).getBody().get("code");
        assertEquals(
                HttpStatus.UNAUTHORIZED,
                post(
                                "exchange",
                                null,
                                Map.of("code", code, "verifier", "x".repeat(43), "device", "Mac"))
                        .getStatusCode());
        String session = exchange(code);
        assertNull(exchange(code));
        var profile = me(session);
        assertEquals(HttpStatus.OK, profile.getStatusCode());
        assertEquals(
                HttpStatus.UNAUTHORIZED,
                post("auth/confirm", jwt, attempt(first, false)).getStatusCode());
        var changed = token("one", "b@example.com", "test-project", true, 300);
        assertEquals(Map.of("step", "verify"), post("auth/start", changed, Map.of()).getBody());
        String second = Authenticator.code(seed, Instant.now().getEpochSecond() / 30 + 1);
        String other =
                exchange(
                        (String)
                                post("auth/confirm", changed, attempt(second, false))
                                        .getBody()
                                        .get("code"));
        assertEquals(profile.getBody().get("id"), me(other).getBody().get("id"));
        assertEquals("b@example.com", me(other).getBody().get("email"));
        var headers = new HttpHeaders();
        headers.setBearerAuth(other);
        var devices = (List<Map>) me(session).getBody().get("devices");
        assertEquals(2, devices.size());
        var old =
                devices.stream()
                        .filter(d -> Boolean.TRUE.equals(d.get("current")))
                        .findFirst()
                        .orElseThrow();
        http.exchange(
                "/api/v1/me/devices/" + old.get("id"),
                HttpMethod.DELETE,
                new HttpEntity<>(headers),
                String.class);
        assertEquals(HttpStatus.UNAUTHORIZED, me(session).getStatusCode());
        assertEquals(HttpStatus.OK, me(other).getStatusCode());
        var edit =
                http.exchange(
                        "/api/v1/me",
                        HttpMethod.PUT,
                        new HttpEntity<>(Map.of("name", "Reader", "avatar", "STAR"), headers),
                        Map.class);
        assertEquals("Reader", edit.getBody().get("name"));
        assertEquals("STAR", me(other).getBody().get("avatar"));
        http.exchange(
                "/api/v1/me/session", HttpMethod.DELETE, new HttpEntity<>(headers), String.class);
        assertEquals(HttpStatus.UNAUTHORIZED, me(other).getStatusCode());
    }

    @Test
    void signedInAccountsCannotReadSandboxPages() throws Exception {
        String session = enroll(token("two", "a@example.com", "test-project", true, 300));
        var headers = new HttpHeaders();
        headers.setBearerAuth(session);
        assertEquals(
                HttpStatus.FORBIDDEN,
                http.exchange(
                                "/api/v1/pages",
                                HttpMethod.GET,
                                new HttpEntity<>(headers),
                                String.class)
                        .getStatusCode());
    }

    @Test
    void rejectInvalidUnverifiedExpiredAndForeignTokens() throws Exception {
        assertEquals(HttpStatus.UNAUTHORIZED, me(null).getStatusCode());
        String valid = token("three", "a@example.com", "test-project", true, 300);
        for (String invalid :
                List.of(
                        "broken",
                        valid + "abcd",
                        token("three", "a@example.com", "test-project", false, 300),
                        token("three", "a@example.com", "test-project", true, 300, "google.com"),
                        token("three", "a@example.com", "test-project", true, -1),
                        token("three", "a@example.com", "foreign", true, 300)))
            assertEquals(
                    HttpStatus.UNAUTHORIZED, post("auth/start", invalid, Map.of()).getStatusCode());
        post("auth/start", valid, Map.of());
        for (int i = 0; i < 5; i++)
            assertEquals(
                    HttpStatus.UNAUTHORIZED,
                    post("auth/confirm", valid, attempt("wrong", true)).getStatusCode());
        assertEquals(
                HttpStatus.TOO_MANY_REQUESTS, post("auth/start", valid, Map.of()).getStatusCode());
    }

    private <T> ResponseEntity<T> pages(String bearer, String route, Write write, Class<T> type) {
        var headers = new HttpHeaders();
        headers.setBearerAuth(bearer);
        return http.exchange(
                "/api/v1/me/pages" + route,
                write == null ? HttpMethod.GET : HttpMethod.PUT,
                new HttpEntity<>(write, headers),
                type);
    }

    @Test
    void ownedPagesSurviveDeviceSwitchAndRejectConflictingOrForeignWrites() throws Exception {
        String jwt = token("owner", "owner@example.org", "test-project", true, 300);
        String first = enroll(jwt);
        String code = Authenticator.code(lastSeed, Instant.now().getEpochSecond() / 30 + 1);
        String second =
                exchange(
                        (String)
                                post("auth/confirm", jwt, attempt(code, false))
                                        .getBody()
                                        .get("code"));
        UUID owner = UUID.fromString((String) me(first).getBody().get("id"));
        UUID id = UUID.randomUUID(), root = UUID.randomUUID(), child = UUID.randomUUID();
        var task = new Task(UUID.randomUUID(), "Plan", true);
        var reward = new Reward(UUID.randomUUID(), "Points", true, 100);
        var parent =
                new Node(
                        root,
                        "Plan",
                        "",
                        5.0,
                        3.0,
                        false,
                        List.of(),
                        List.of(task),
                        List.of(reward),
                        owner);
        var next =
                new Node(
                        child,
                        "Deliver",
                        "",
                        12.0,
                        16.0,
                        false,
                        List.of(root),
                        List.of(),
                        List.of(),
                        null);
        var page = new CloudPage(id, "Reading", List.of(parent, next));
        String route = "/" + id;
        var create = new Write(0L, page);
        var result = pages(first, route, create, Snapshot.class);
        assertEquals(HttpStatus.OK, result.getStatusCode());
        assertEquals(1, result.getBody().revision());
        assertEquals(result.getBody(), pages(second, route, null, Snapshot.class).getBody());
        assertEquals(result.getBody(), pages(first, route, create, Snapshot.class).getBody());
        assertEquals(1, pages(second, "", null, Summary[].class).getBody().length);
        var newer = new Write(1L, new CloudPage(id, "Published", page.quests()));
        var updated = pages(second, route, newer, Snapshot.class).getBody();
        assertEquals(2L, updated.revision());
        assertEquals(2L, updated.entityRevisions().get(id));
        assertEquals(1L, updated.entityRevisions().get(task.id()));
        assertEquals(updated, pages(second, route, newer, Snapshot.class).getBody());
        assertEquals(
                HttpStatus.CONFLICT,
                pages(first, route, new Write(1L, page), String.class).getStatusCode());
        assertEquals(updated, pages(first, route, null, Snapshot.class).getBody());

        String stranger = enroll(token("stranger", "other@example.org", "test-project", true, 300));
        assertEquals(
                HttpStatus.NOT_FOUND, pages(stranger, route, null, String.class).getStatusCode());
        assertEquals(0, pages(stranger, "", null, Summary[].class).getBody().length);
        assertEquals(
                HttpStatus.BAD_REQUEST,
                pages(stranger, route, create, String.class).getStatusCode());
        var cyclic =
                new Node(
                        root,
                        "Circular",
                        "",
                        0.0,
                        0.0,
                        false,
                        List.of(child),
                        List.of(),
                        List.of(),
                        null);
        assertEquals(
                HttpStatus.BAD_REQUEST,
                pages(
                                first,
                                route,
                                new Write(2L, new CloudPage(id, "Cycle", List.of(cyclic, next))),
                                String.class)
                        .getStatusCode());
        assertEquals(updated, pages(first, route, null, Snapshot.class).getBody());
    }

    private String signedIn(String name) throws Exception {
        return enroll(token(name, name + "@example.org", "test-project", true, 300));
    }

    private UUID accountId(String session) {
        return UUID.fromString((String) me(session).getBody().get("id"));
    }

    private int request(String session, HttpMethod method, String path, Object body) {
        var headers = new HttpHeaders();
        if (session != null) headers.setBearerAuth(session);
        return http.exchange(
                        "/api/v1/me/pages" + path,
                        method,
                        new HttpEntity<>(body, headers),
                        String.class)
                .getStatusCode()
                .value();
    }

    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    private <T> ResponseEntity<T> sharing(
            String session,
            HttpMethod method,
            String path,
            Object body,
            String link,
            Class<T> type) {
        HttpHeaders headers = new HttpHeaders();
        if (session != null) headers.setBearerAuth(session);
        if (link != null) headers.set("X-Page-Link", link);
        return http.exchange("/api/v1/" + path, method, new HttpEntity<>(body, headers), type);
    }

    private Invitation invite(String owner, String recipient, String path, Role role) {
        String address = (String) me(recipient).getBody().get("email");
        assertEquals(
                200,
                request(owner, HttpMethod.POST, path + "/invitations", new Invite(address, role)));
        return sharing(recipient, HttpMethod.GET, "me/invitations", null, null, Invitation[].class)
                .getBody()[0];
    }

    private int accept(String recipient, Invitation invitation) {
        return sharing(
                        recipient,
                        HttpMethod.POST,
                        "me/invitations/" + invitation.id() + "/accept",
                        null,
                        null,
                        String.class)
                .getStatusCode()
                .value();
    }

    @Test
    void sharingRequiresConsentAndChecksEveryLinkRequest() throws Exception {
        String owner = signedIn("sharing-owner"),
                member = signedIn("sharing-member"),
                outsider = signedIn("sharing-other");
        UUID id = UUID.randomUUID();
        String page = "/" + id, path = "me/pages" + page;
        var doc = new CloudPage(id, "Original", List.of());
        assertEquals(200, request(owner, HttpMethod.PUT, page, new Write(0L, doc)));
        var invitation = invite(owner, member, page, Role.EDITOR);
        assertEquals(invitation, invite(owner, member, page, Role.EDITOR));
        assertEquals(
                1,
                sharing(owner, HttpMethod.GET, path + "/sharing", null, null, Access.class)
                        .getBody()
                        .pending()
                        .size());
        assertEquals(404, request(member, HttpMethod.GET, page, null));
        assertEquals(404, accept(outsider, invitation));
        assertEquals(
                200,
                sharing(
                                member,
                                HttpMethod.DELETE,
                                "me/invitations/" + invitation.id(),
                                null,
                                null,
                                String.class)
                        .getStatusCode()
                        .value());
        assertEquals(404, accept(member, invitation));
        var replaced = invite(owner, member, page, Role.VIEWER);
        var latest = invite(owner, member, page, Role.EDITOR);
        assertEquals(404, accept(member, replaced));
        assertEquals(200, accept(member, latest));
        assertEquals(404, accept(member, latest));
        var options = new LinkRequest(Role.EDITOR, 7);
        assertEquals(403, request(member, HttpMethod.PUT, page + "/link", options));
        assertEquals(
                403,
                request(
                        member,
                        HttpMethod.POST,
                        page + "/invitations",
                        new Invite("x@example.org", Role.EDITOR)));
        assertEquals(
                400,
                request(owner, HttpMethod.PUT, page + "/link", new LinkRequest(Role.OWNER, 7)));
        String token =
                sharing(owner, HttpMethod.PUT, path + "/link", options, null, Secret.class)
                        .getBody()
                        .token();
        assertEquals(
                Authenticator.digest(token),
                jdbc.queryForObject(
                        "SELECT digest FROM page_links WHERE page_id=?", String.class, id));
        assertEquals(
                401,
                sharing(null, HttpMethod.POST, "shared", null, token, String.class)
                        .getStatusCode()
                        .value());
        assertEquals(
                Role.EDITOR,
                sharing(outsider, HttpMethod.POST, "shared", null, token, Snapshot.class)
                        .getBody()
                        .role());
        var edit = new Write(2L, new CloudPage(id, "Edited", List.of()));
        assertEquals(
                401,
                sharing(null, HttpMethod.PUT, path, edit, token, String.class)
                        .getStatusCode()
                        .value());
        assertEquals(
                200,
                sharing(outsider, HttpMethod.PUT, path, edit, token, String.class)
                        .getStatusCode()
                        .value());
        assertEquals(404, request(outsider, HttpMethod.GET, page, null));
        String next =
                sharing(
                                owner,
                                HttpMethod.PUT,
                                path + "/link",
                                new LinkRequest(Role.COMMENTER, 1),
                                null,
                                Secret.class)
                        .getBody()
                        .token();
        assertEquals(
                404,
                sharing(outsider, HttpMethod.PUT, path, edit, token, String.class)
                        .getStatusCode()
                        .value());
        assertEquals(
                403,
                sharing(outsider, HttpMethod.PUT, path, edit, next, String.class)
                        .getStatusCode()
                        .value());
        assertEquals(200, request(owner, HttpMethod.DELETE, page + "/link", null));
        assertEquals(
                404,
                sharing(outsider, HttpMethod.POST, "shared", null, next, String.class)
                        .getStatusCode()
                        .value());
        String last =
                sharing(owner, HttpMethod.PUT, path + "/link", options, null, Secret.class)
                        .getBody()
                        .token();
        jdbc.update("UPDATE page_links SET expires_at=now() WHERE page_id=?", id);
        assertEquals(
                404,
                sharing(outsider, HttpMethod.POST, "shared", null, last, String.class)
                        .getStatusCode()
                        .value());
        assertEquals(
                404,
                sharing(outsider, HttpMethod.PUT, path, edit, last, String.class)
                        .getStatusCode()
                        .value());
        var assigned =
                new Node(
                        UUID.randomUUID(),
                        "Prepare",
                        "",
                        1.0,
                        2.0,
                        false,
                        List.of(),
                        List.of(),
                        List.of(),
                        accountId(member));
        assertEquals(
                200,
                request(
                        owner,
                        HttpMethod.PUT,
                        page,
                        new Write(3L, new CloudPage(id, "Assigned", List.of(assigned)))));
        String active =
                sharing(owner, HttpMethod.PUT, path + "/link", options, null, Secret.class)
                        .getBody()
                        .token();
        var preview =
                sharing(outsider, HttpMethod.POST, "shared", null, active, Snapshot.class)
                        .getBody();
        assertNull(preview.page().quests().getFirst().assignedTo());
        var change = new Write(4L, new CloudPage(id, "Retitled", preview.page().quests()));
        assertEquals(
                200,
                sharing(outsider, HttpMethod.PUT, path, change, active, String.class)
                        .getStatusCode()
                        .value());
        assertEquals(
                assigned,
                pages(owner, page, null, Snapshot.class).getBody().page().quests().getFirst());
        var pending = invite(owner, outsider, page, Role.VIEWER);
        assertEquals(
                200,
                request(
                        owner,
                        HttpMethod.PUT,
                        page + "/owner",
                        new Transfer(5L, accountId(member))));
        assertEquals(404, accept(outsider, pending));
        assertEquals(
                404,
                sharing(outsider, HttpMethod.POST, "shared", null, active, String.class)
                        .getStatusCode()
                        .value());
    }

    private int act(
            String actor, String path, long revision, UUID quest, Action action, UUID target) {
        return request(
                actor,
                HttpMethod.POST,
                path + "/progress",
                new Command(revision, quest, action, target));
    }

    private Snapshot saved(String session, String path) {
        return pages(session, path, null, Snapshot.class).getBody();
    }

    /** A barrier makes independent HTTP requests compete for the same revision. */
    private List<Integer> race(Callable<Integer> first, Callable<Integer> second) throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var left =
                    pool.submit(
                            () -> {
                                barrier.await();
                                return first.call();
                            });
            var right =
                    pool.submit(
                            () -> {
                                barrier.await();
                                return second.call();
                            });
            return List.of(left.get(), right.get());
        }
    }

    private int pollStatus(String actor, String path, String version, String link) {
        var headers = new HttpHeaders();
        if (actor != null) headers.setBearerAuth(actor);
        headers.set("X-QuestBook-Version", version);
        if (link != null) headers.set("X-Page-Link", link);
        return http.exchange(
                        link == null ? "/api/v1/me/pages" + path : "/api/v1/shared",
                        link == null ? HttpMethod.GET : HttpMethod.POST,
                        new HttpEntity<>(headers),
                        String.class)
                .getStatusCode()
                .value();
    }

    @Test
    void guestCompletionDoesNotGrantUploaderXpAndLinkPollsCheckAuthorization() throws Exception {
        String owner = signedIn("import-owner"), editor = signedIn("link-editor");
        UUID id = UUID.randomUUID(), quest = UUID.randomUUID();
        String path = "/" + id;
        var node =
                new Node(
                        quest,
                        "Guest",
                        "",
                        0.0,
                        0.0,
                        true,
                        List.of(),
                        List.of(),
                        List.of(new Reward(UUID.randomUUID(), "Reward", false, 10)),
                        null);
        assertEquals(
                200,
                request(
                        owner,
                        HttpMethod.PUT,
                        path,
                        new Write(0L, new CloudPage(id, "Imported", List.of(node)))));
        assertTrue(saved(owner, path).progress().mine().isEmpty());
        assertEquals(403, act(owner, path, 1, quest, Action.CLAIM_ALL, null));
        assertEquals(204, pollStatus(owner, path, "1:0:OWNER", null));
        assertEquals(404, pollStatus(editor, path, "1:0:OWNER", null));
        String link =
                sharing(
                                owner,
                                HttpMethod.PUT,
                                "me/pages" + path + "/link",
                                new LinkRequest(Role.EDITOR, 1),
                                null,
                                Secret.class)
                        .getBody()
                        .token();
        assertEquals(401, pollStatus(null, path, "1:0:VIEWER", link));
        assertEquals(204, pollStatus(editor, path, "1:0:EDITOR", link));
        String route = "me/pages" + path + "/progress";
        var reopen = new Command(1L, quest, Action.REOPEN, null);
        assertEquals(
                401,
                sharing(null, HttpMethod.POST, route, reopen, link, String.class)
                        .getStatusCode()
                        .value());
        assertEquals(
                200,
                sharing(editor, HttpMethod.POST, route, reopen, link, Snapshot.class)
                        .getStatusCode()
                        .value());
        assertEquals(200, pollStatus(owner, path, "1:0:OWNER", null));
        var complete = new Command(2L, quest, Action.COMPLETE, null);
        assertEquals(
                Set.of(quest),
                sharing(editor, HttpMethod.POST, route, complete, link, Snapshot.class)
                        .getBody()
                        .progress()
                        .mine());
        assertEquals(403, act(owner, path, 3, quest, Action.CLAIM_ALL, null));
        var claim = new Command(3L, quest, Action.CLAIM_ALL, null);
        assertEquals(
                10,
                sharing(editor, HttpMethod.POST, route, claim, link, Snapshot.class)
                        .getBody()
                        .progress()
                        .xp());
        assertEquals(204, pollStatus(editor, path, "4:10:EDITOR", link));
        assertEquals(200, request(owner, HttpMethod.DELETE, path + "/link", null));
        assertEquals(404, pollStatus(editor, path, "4:10:EDITOR", link));
        assertEquals(
                404,
                sharing(editor, HttpMethod.POST, route, claim, link, String.class)
                        .getStatusCode()
                        .value());
    }

    @Test
    void concurrentCompletionAndClaimsHaveOneRecipient() throws Exception {
        String owner = signedIn("progress-owner"), editor = signedIn("progress-editor");
        UUID page = UUID.randomUUID(), quest = UUID.randomUUID(), reward = UUID.randomUUID();
        String path = "/" + page;
        var node =
                new Node(
                        quest,
                        "Manual",
                        "",
                        1.0,
                        1.0,
                        false,
                        List.of(),
                        List.of(),
                        List.of(
                                new Reward(reward, "First", false, 20),
                                new Reward(UUID.randomUUID(), "Second", false, 30)),
                        accountId(owner));
        var doc = new CloudPage(page, "Co-op", List.of(node));
        assertEquals(200, request(owner, HttpMethod.PUT, path, new Write(0L, doc)));
        assertEquals(200, accept(editor, invite(owner, editor, path, Role.EDITOR)));
        var completed =
                race(
                        () -> act(owner, path, 2, quest, Action.COMPLETE, null),
                        () -> act(editor, path, 2, quest, Action.COMPLETE, null));
        assertEquals(List.of(200, 409), completed.stream().sorted().toList());
        var winner = completed.getFirst() == 200 ? owner : editor;
        var other = winner.equals(owner) ? editor : owner;
        assertEquals(Set.of(quest), saved(winner, path).progress().mine());
        assertTrue(saved(other, path).progress().mine().isEmpty());
        assertEquals(403, act(other, path, 3, quest, Action.CLAIM, reward));
        assertEquals(200, act(other, path, 3, quest, Action.REOPEN, null));
        assertTrue(saved(winner, path).progress().completedBy().isEmpty());
        assertEquals(200, act(other, path, 4, quest, Action.COMPLETE, null));
        assertEquals(403, act(winner, path, 5, quest, Action.CLAIM_ALL, null));
        var results =
                race(
                        () -> act(other, path, 5, quest, Action.CLAIM, reward),
                        () -> act(other, path, 5, quest, Action.CLAIM, reward));
        assertEquals(List.of(200, 409), results.stream().sorted().toList());
        assertEquals(20, saved(other, path).progress().xp());
        assertEquals(403, act(owner, path, 6, quest, Action.REOPEN, null));
        assertEquals(400, request(owner, HttpMethod.PUT, path, new Write(6L, doc)));
        assertEquals(
                400,
                request(
                        owner,
                        HttpMethod.PUT,
                        path,
                        new Write(6L, new CloudPage(page, "Erase", List.of()))));
        assertEquals(200, act(other, path, 6, quest, Action.CLAIM_ALL, null));
        assertEquals(409, act(other, path, 7, quest, Action.CLAIM_ALL, null));
        assertEquals(50, saved(other, path).progress().xp());
        assertEquals(0, saved(winner, path).progress().xp());
        assertEquals(
                2,
                saved(owner, path).progress().recent().stream()
                        .filter(e -> e.action().equals("CLAIM"))
                        .count());
        assertEquals(
                200,
                request(
                        owner,
                        HttpMethod.PUT,
                        path + "/owner",
                        new Transfer(7L, accountId(editor))));
        assertEquals(Set.of(quest), saved(other, path).progress().mine());
        assertEquals(403, act(editor, path, 8, quest, Action.REOPEN, null));
    }

    @Test
    void lastTaskDeterminesRecipientAndPrerequisitesAndRolesAreEnforced() throws Exception {
        String owner = signedIn("tasks-owner"), editor = signedIn("tasks-editor");
        UUID page = UUID.randomUUID(),
                root = UUID.randomUUID(),
                quest = UUID.randomUUID(),
                a = UUID.randomUUID(),
                b = UUID.randomUUID();
        String path = "/" + page;
        var first =
                new Node(root, "Start", "", 0.0, 0.0, false, List.of(), List.of(), List.of(), null);
        var tasks =
                new Node(
                        quest,
                        "Team",
                        "",
                        2.0,
                        3.0,
                        false,
                        List.of(root),
                        List.of(new Task(a, "A", false), new Task(b, "B", false)),
                        List.of(new Reward(UUID.randomUUID(), "Finish", false, 100)),
                        accountId(owner));
        assertEquals(
                200,
                request(
                        owner,
                        HttpMethod.PUT,
                        path,
                        new Write(0L, new CloudPage(page, "Team", List.of(first, tasks)))));
        assertEquals(200, accept(editor, invite(owner, editor, path, Role.VIEWER)));
        assertEquals(401, act(null, path, 2, root, Action.COMPLETE, null));
        assertEquals(403, act(editor, path, 2, root, Action.COMPLETE, null));
        String member = path + "/members/" + accountId(editor);
        assertEquals(200, request(owner, HttpMethod.PUT, member, new Grant(2L, Role.COMMENTER)));
        assertEquals(403, act(editor, path, 3, root, Action.COMPLETE, null));
        assertEquals(200, request(owner, HttpMethod.PUT, member, new Grant(3L, Role.EDITOR)));
        assertEquals(403, act(editor, path, 4, quest, Action.CHECK, a));
        assertEquals(200, act(owner, path, 4, root, Action.COMPLETE, null));
        assertTrue(saved(editor, path).page().quests().getFirst().manual());
        assertEquals(200, act(owner, path, 5, quest, Action.CHECK, a));
        assertEquals(200, act(editor, path, 6, quest, Action.CHECK, b));
        assertEquals(Set.of(quest), saved(editor, path).progress().mine());
        assertEquals(403, act(owner, path, 7, quest, Action.CLAIM_ALL, null));
        var outcome =
                race(
                        () -> act(editor, path, 7, quest, Action.CLAIM_ALL, null),
                        () -> act(owner, path, 7, quest, Action.UNCHECK, a));
        assertEquals(List.of(200, 409), outcome.stream().sorted().toList());
        long revision = 8;
        if (outcome.getFirst() != 200) {
            assertEquals(0, saved(editor, path).progress().xp());
            assertEquals(200, act(editor, path, 8, quest, Action.CHECK, a));
            assertEquals(200, act(editor, path, 9, quest, Action.CLAIM_ALL, null));
            revision = 10;
        }
        assertEquals(403, act(owner, path, revision, quest, Action.UNCHECK, b));
        assertEquals(100, saved(editor, path).progress().xp());
        assertEquals(0, saved(owner, path).progress().xp());
        assertEquals(
                200, request(owner, HttpMethod.DELETE, member + "?revision=" + revision, null));
        assertEquals(404, act(editor, path, revision, quest, Action.CLAIM_ALL, null));
    }

    @Test
    void libraryRolesRevocationAndPrivatePreferences() throws Exception {
        String owner = signedIn("library-owner"),
                member = signedIn("library-member"),
                stranger = signedIn("library-stranger");
        UUID id = UUID.randomUUID(), user = accountId(member);
        String page = "/" + id, roster = page + "/members", grant = roster + "/" + user;
        CloudPage doc = new CloudPage(id, "Book", List.of());
        var create = new Write(0L, doc);
        assertEquals(200, request(owner, HttpMethod.PUT, page, create));
        assertEquals(401, request(null, HttpMethod.GET, roster, null));
        assertEquals(404, request(stranger, HttpMethod.PUT, grant, new Grant(1L, Role.EDITOR)));
        assertEquals(
                404, request(stranger, HttpMethod.PUT, page + "/sidebar", new Sidebar(true, 1)));
        assertEquals(400, request(owner, HttpMethod.PUT, grant, new Grant(1L, Role.OWNER)));
        assertEquals(
                403,
                request(
                        owner,
                        HttpMethod.DELETE,
                        roster + "/" + accountId(owner) + "?revision=1",
                        null));
        assertEquals(404, request(owner, HttpMethod.PUT, grant, new Grant(1L, Role.VIEWER)));
        assertEquals(200, accept(member, invite(owner, member, page, Role.VIEWER)));
        assertEquals(409, request(owner, HttpMethod.PUT, grant, new Grant(1L, Role.EDITOR)));
        assertEquals(200, request(member, HttpMethod.PUT, page + "/sidebar", new Sidebar(true, 9)));
        var summary = pages(member, "", null, Summary[].class).getBody()[0];
        assertEquals(Role.VIEWER, summary.role());
        assertTrue(summary.pinned());
        assertEquals(9, summary.position());
        assertFalse(pages(owner, "", null, Summary[].class).getBody()[0].pinned());
        for (Role role : List.of(Role.VIEWER, Role.COMMENTER, Role.EDITOR)) {
            long revision = 2L + List.of(Role.VIEWER, Role.COMMENTER, Role.EDITOR).indexOf(role);
            if (role != Role.VIEWER)
                assertEquals(
                        200, request(owner, HttpMethod.PUT, grant, new Grant(revision - 1, role)));
            Snapshot current = pages(member, page, null, Snapshot.class).getBody();
            assertEquals(role, current.role());
            assertEquals(revision, current.revision());
            assertEquals(403, request(member, HttpMethod.GET, roster, null));
            assertEquals(
                    403, request(member, HttpMethod.PUT, grant, new Grant(revision, Role.EDITOR)));
            assertEquals(
                    403,
                    request(member, HttpMethod.PUT, page + "/owner", new Transfer(revision, user)));
            assertEquals(
                    403, request(member, HttpMethod.DELETE, page + "?revision=" + revision, null));
            assertEquals(403, request(member, HttpMethod.PUT, page, create));
            if (!role.canEdit())
                assertEquals(403, request(member, HttpMethod.PUT, page, new Write(revision, doc)));
        }
        var assigned =
                new Node(
                        UUID.randomUUID(),
                        "Prepare",
                        "",
                        1.0,
                        2.0,
                        false,
                        List.of(),
                        List.of(),
                        List.of(),
                        user);
        var update = new Write(4L, new CloudPage(id, "Shared", List.of(assigned)));
        assertEquals(200, request(member, HttpMethod.PUT, page, update));
        assertEquals(200, request(member, HttpMethod.PUT, page, update));
        assertEquals(409, request(owner, HttpMethod.PUT, page, new Write(4L, doc)));
        assertEquals(200, request(owner, HttpMethod.PUT, grant, new Grant(5L, Role.COMMENTER)));
        assertEquals(403, request(member, HttpMethod.PUT, page, update));
        assertNull(
                pages(owner, page, null, Snapshot.class)
                        .getBody()
                        .page()
                        .quests()
                        .getFirst()
                        .assignedTo());
        assertEquals(200, request(owner, HttpMethod.DELETE, grant + "?revision=6", null));
        assertEquals(404, request(member, HttpMethod.PUT, page, update));
        assertEquals(404, request(member, HttpMethod.GET, page, null));
        assertEquals(404, request(member, HttpMethod.PUT, page + "/sidebar", new Sidebar(true, 2)));
        assertEquals(0, pages(member, "", null, Summary[].class).getBody().length);
        assertEquals(409, request(owner, HttpMethod.PUT, grant, new Grant(1L, Role.VIEWER)));
        assertEquals(200, accept(member, invite(owner, member, page, Role.VIEWER)));
        assertFalse(pages(member, "", null, Summary[].class).getBody()[0].pinned());
        assertEquals(200, request(member, HttpMethod.DELETE, grant + "?revision=8", null));
        assertEquals(404, request(member, HttpMethod.GET, page, null));
    }

    @Test
    void onlyOneConcurrentTransferWinsAndPrivateCopiesStaySeparate() throws Exception {
        String owner = signedIn("transfer-owner"),
                one = signedIn("transfer-one"),
                two = signedIn("transfer-two"),
                independent = signedIn("transfer-independent");
        UUID id = UUID.randomUUID(), first = accountId(one), second = accountId(two);
        String path = "/" + id, members = path + "/members", transfer = path + "/owner";
        var create = new Write(0L, new CloudPage(id, "Private", List.of()));
        assertEquals(200, request(owner, HttpMethod.PUT, path, create));
        assertEquals(200, request(independent, HttpMethod.PUT, path, create));
        assertEquals(409, accept(independent, invite(owner, independent, path, Role.VIEWER)));
        assertEquals(404, request(owner, HttpMethod.PUT, transfer, new Transfer(1L, first)));
        assertEquals(200, accept(one, invite(owner, one, path, Role.EDITOR)));
        assertEquals(200, accept(two, invite(owner, two, path, Role.VIEWER)));
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a =
                    pool.submit(
                            () ->
                                    request(
                                            owner,
                                            HttpMethod.PUT,
                                            transfer,
                                            new Transfer(3L, first)));
            var b =
                    pool.submit(
                            () ->
                                    request(
                                            owner,
                                            HttpMethod.PUT,
                                            transfer,
                                            new Transfer(3L, second)));
            var results = List.of(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS));
            assertEquals(1, Collections.frequency(results, 200));
            assertTrue(
                    results.stream()
                            .allMatch(status -> Set.of(200, 403, 404, 409).contains(status)));
        }
        assertEquals(Role.EDITOR, pages(owner, path, null, Snapshot.class).getBody().role());
        assertEquals(403, request(owner, HttpMethod.PUT, transfer, new Transfer(3L, first)));
        String winner =
                pages(one, path, null, Snapshot.class).getBody().role() == Role.OWNER ? one : two;
        var roster = pages(winner, members, null, Member[].class).getBody();
        assertEquals(3, roster.length);
        assertEquals(1, Arrays.stream(roster).filter(m -> m.role() == Role.OWNER).count());
        assertEquals(200, request(winner, HttpMethod.DELETE, path + "?revision=4", null));
        for (var user : List.of(owner, one, two))
            assertEquals(404, request(user, HttpMethod.GET, path, null));
        assertEquals(Role.OWNER, pages(independent, path, null, Snapshot.class).getBody().role());
    }

    private Operation edit(long revision, CloudPage page) {
        return new Operation(UUID.randomUUID(), revision, page, null, null);
    }

    private Operation undo(long revision, Operation op) {
        return new Operation(UUID.randomUUID(), revision, null, null, op.id());
    }

    @Test
    void inverseMovesPreserveOtherEditorsQuestsAndCompletions() throws Exception {
        String owner = signedIn("move-owner"),
                writer = signedIn("add-editor"),
                player = signedIn("play-editor");
        UUID id = UUID.randomUUID(), quest = UUID.randomUUID();
        String path = "/" + id, ops = path + "/operations";
        var rewards = List.of(new Reward(UUID.randomUUID(), "Gold", false, 25));
        var original =
                new Node(quest, "Start", "", 1d, 1d, false, List.of(), List.of(), rewards, null);
        var moved =
                new Node(quest, "Start", "", 20d, 30d, false, List.of(), List.of(), rewards, null);
        var added =
                new Node(
                        UUID.randomUUID(),
                        "Extra",
                        "",
                        5d,
                        5d,
                        false,
                        List.of(),
                        List.of(),
                        List.of(),
                        null);
        assertEquals(
                200,
                request(
                        owner,
                        HttpMethod.PUT,
                        path,
                        new Write(0L, new CloudPage(id, "Map", List.of(original)))));
        assertEquals(200, accept(writer, invite(owner, writer, path, Role.EDITOR)));
        assertEquals(200, accept(player, invite(owner, player, path, Role.EDITOR)));
        var move = edit(3, new CloudPage(id, "Map", List.of(moved)));
        assertEquals(200, request(owner, HttpMethod.POST, ops, move));
        var add = edit(4, new CloudPage(id, "Map", List.of(moved, added)));
        assertEquals(200, request(writer, HttpMethod.POST, ops, add));
        var complete =
                new Operation(
                        UUID.randomUUID(),
                        5L,
                        null,
                        new Command(5L, quest, Action.COMPLETE, null),
                        null);
        assertEquals(200, request(player, HttpMethod.POST, ops, complete));
        assertEquals(409, request(writer, HttpMethod.POST, ops, undo(6, move)));
        assertEquals(
                409,
                request(
                        owner,
                        HttpMethod.POST,
                        ops,
                        new Operation(move.id(), 6L, add.page(), null, null)));
        var inverse = undo(6, move);
        assertEquals(200, request(owner, HttpMethod.POST, ops, inverse));
        assertEquals(200, request(owner, HttpMethod.POST, ops, move));
        var state = saved(player, path);
        assertEquals(7, state.revision());
        assertEquals(added, state.page().quests().getLast());
        assertEquals(1d, state.page().quests().getFirst().x());
        assertTrue(state.page().quests().getFirst().manual());
        assertEquals(Set.of(quest), state.progress().mine());
        var feed =
                sharing(
                                owner,
                                HttpMethod.GET,
                                "me/pages" + path + "/changes?after=3",
                                null,
                                null,
                                Changes.class)
                        .getBody();
        assertFalse(feed.reset());
        assertEquals(
                List.of(4L, 5L, 6L, 7L), feed.changes().stream().map(Change::revision).toList());
        assertNull(feed.changes().get(1).operationId());
        assertEquals(move.id(), feed.changes().getFirst().operationId());
        assertTrue(
                sharing(
                                owner,
                                HttpMethod.GET,
                                "me/pages" + path + "/changes?after=1",
                                null,
                                null,
                                Changes.class)
                        .getBody()
                        .reset());
        assertEquals(409, request(owner, HttpMethod.POST, ops, undo(7, move)));
        assertEquals(200, request(owner, HttpMethod.POST, ops, undo(7, inverse)));
        assertEquals(20d, saved(owner, path).page().quests().getFirst().x());
        var claim =
                new Operation(
                        UUID.randomUUID(),
                        8L,
                        null,
                        new Command(8L, quest, Action.CLAIM_ALL, null),
                        null);
        assertEquals(200, request(player, HttpMethod.POST, ops, claim));
        assertEquals(200, request(player, HttpMethod.POST, ops, claim));
        assertEquals(403, request(player, HttpMethod.POST, ops, undo(9, complete)));
        assertEquals(409, request(player, HttpMethod.POST, ops, undo(9, claim)));
        assertEquals(25, saved(player, path).progress().xp());
        assertEquals(
                200,
                request(
                        owner,
                        HttpMethod.DELETE,
                        path + "/members/" + accountId(writer) + "?revision=9",
                        null));
        assertEquals(404, request(writer, HttpMethod.POST, ops, add));
        assertEquals(404, request(writer, HttpMethod.GET, path + "/changes?after=9", null));
    }

    @Test
    void linkedChangesHideAssignmentsAndOverlappingMovesBlockUndo() throws Exception {
        var owner = signedIn("feed-owner");
        var editor = signedIn("feed-editor");
        UUID id = UUID.randomUUID(), quest = UUID.randomUUID();
        String path = "/" + id, root = "me/pages" + path;
        var first =
                new Node(
                        quest,
                        "Start",
                        "",
                        1d,
                        1d,
                        false,
                        List.of(),
                        List.of(),
                        List.of(),
                        accountId(owner));
        assertEquals(
                200,
                request(
                        owner,
                        HttpMethod.PUT,
                        path,
                        new Write(0L, new CloudPage(id, "Map", List.of(first)))));
        var link =
                sharing(
                                owner,
                                HttpMethod.PUT,
                                root + "/link",
                                new LinkRequest(Role.EDITOR, 1),
                                null,
                                Secret.class)
                        .getBody()
                        .token();
        var next =
                new Node(quest, "Start", "", 3d, 1d, false, List.of(), List.of(), List.of(), null);
        var move = edit(1, new CloudPage(id, "Map", List.of(next)));
        var result =
                sharing(editor, HttpMethod.POST, root + "/operations", move, link, Snapshot.class)
                        .getBody();
        assertEquals(2, result.revision());
        assertTrue(result.collaboration());
        assertNull(result.page().quests().getFirst().assignedTo());
        var moved =
                new Node(
                        quest,
                        "Start",
                        "",
                        6d,
                        1d,
                        false,
                        List.of(),
                        List.of(),
                        List.of(),
                        accountId(owner));
        assertEquals(accountId(owner), saved(owner, path).page().quests().getFirst().assignedTo());
        assertEquals(
                200,
                request(
                        owner,
                        HttpMethod.POST,
                        path + "/operations",
                        edit(2, new CloudPage(id, "Map", List.of(moved)))));
        var feed =
                sharing(
                                editor,
                                HttpMethod.GET,
                                root + "/changes?after=1",
                                null,
                                link,
                                Changes.class)
                        .getBody();
        assertNull(feed.snapshot().page().quests().getFirst().assignedTo());
        assertNull(feed.changes().getLast().operationId());
        assertEquals(
                409,
                sharing(
                                editor,
                                HttpMethod.POST,
                                root + "/operations",
                                undo(3, move),
                                link,
                                String.class)
                        .getStatusCode()
                        .value());
        assertEquals(moved, saved(owner, path).page().quests().getFirst());
        assertEquals(200, request(owner, HttpMethod.DELETE, path + "/link", null));
        assertEquals(
                404,
                sharing(editor, HttpMethod.GET, root + "/changes?after=3", null, link, String.class)
                        .getStatusCode()
                        .value());
        assertEquals(
                404,
                sharing(editor, HttpMethod.POST, root + "/operations", move, link, String.class)
                        .getStatusCode()
                        .value());
    }

    @Test
    void discussionHasIndependentPermissionsNotificationsAndModeration() throws Exception {
        var owner = signedIn("discussion-owner");
        var writer = signedIn("discussion-member");
        var viewer = signedIn("discussion-viewer");
        UUID id = UUID.randomUUID(), quest = UUID.randomUUID();
        String path = "/" + id, route = path + "/comments", root = "me/pages" + route;
        var node =
                new Node(quest, "First", "", 1d, 1d, false, List.of(), List.of(), List.of(), null);
        var page = new CloudPage(id, "Map", List.of(node));
        assertEquals(200, request(owner, HttpMethod.PUT, path, new Write(0L, page)));
        assertEquals(200, accept(writer, invite(owner, writer, path, Role.COMMENTER)));
        assertEquals(200, accept(viewer, invite(owner, viewer, path, Role.VIEWER)));
        var post = new Discussion.Post(UUID.randomUUID(), quest, "Quest note");
        assertEquals(401, request(null, HttpMethod.GET, route, null));
        assertEquals(403, request(viewer, HttpMethod.POST, route, post));
        assertEquals(403, request(writer, HttpMethod.PUT, path, new Write(3L, page)));
        assertEquals(403, act(writer, path, 3, quest, Action.COMPLETE, null));
        assertEquals(
                400,
                request(
                        writer,
                        HttpMethod.POST,
                        route,
                        new Discussion.Post(UUID.randomUUID(), null, " ")));
        assertEquals(
                400,
                request(
                        writer,
                        HttpMethod.POST,
                        route,
                        new Discussion.Post(UUID.randomUUID(), null, "x".repeat(2001))));
        assertEquals(
                404,
                request(
                        writer,
                        HttpMethod.POST,
                        route,
                        new Discussion.Post(UUID.randomUUID(), UUID.randomUUID(), "Unknown")));
        assertEquals(200, request(writer, HttpMethod.POST, route, post));
        assertEquals(200, request(writer, HttpMethod.POST, route, post));
        assertEquals(409, request(owner, HttpMethod.POST, route, post));
        var note = new Discussion.Post(UUID.randomUUID(), null, "Page note");
        assertEquals(200, request(owner, HttpMethod.POST, route, note));
        assertEquals(3, saved(owner, path).revision());
        assertEquals(page, saved(owner, path).page());
        assertEquals(1, saved(owner, path).progress().unreadComments());
        assertEquals(2, pages(viewer, "", null, Summary[].class).getBody()[0].unreadComments());
        assertEquals(200, pollStatus(viewer, path, "3:0:VIEWER:0", null));
        assertEquals(204, pollStatus(viewer, path, "3:0:VIEWER:2", null));
        var thread =
                sharing(
                                viewer,
                                HttpMethod.GET,
                                root + "?quest=" + quest,
                                null,
                                null,
                                Discussion.Batch.class)
                        .getBody();
        assertFalse(thread.canPost());
        assertEquals(1, thread.items().size());
        var item = thread.items().getFirst();
        assertFalse(item.canDelete());
        assertFalse(item.mine());
        assertTrue(item.unread());
        assertEquals("Quest note", item.text());
        assertNotNull(item.author());
        assertEquals(
                200,
                request(
                        viewer,
                        HttpMethod.POST,
                        route + "/read",
                        new Discussion.Seen(List.of(post.id()))));
        assertEquals(1, saved(viewer, path).progress().unreadComments());
        assertEquals(1, saved(owner, path).progress().unreadComments());
        assertEquals(404, request(writer, HttpMethod.DELETE, route + "/" + note.id(), null));
        assertEquals(403, request(viewer, HttpMethod.DELETE, route + "/" + post.id(), null));
        assertEquals(200, request(owner, HttpMethod.DELETE, route + "/" + post.id(), null));
        assertEquals(0, saved(owner, path).progress().unreadComments());
        assertEquals(
                200,
                request(
                        owner,
                        HttpMethod.DELETE,
                        path + "/members/" + accountId(writer) + "?revision=3",
                        null));
        assertEquals(404, request(writer, HttpMethod.GET, route, null));
        assertEquals(404, request(writer, HttpMethod.POST, route, post));
        var link =
                sharing(
                                owner,
                                HttpMethod.PUT,
                                "me/pages" + path + "/link",
                                new LinkRequest(Role.COMMENTER, 1),
                                null,
                                Secret.class)
                        .getBody()
                        .token();
        var linked = new Discussion.Post(UUID.randomUUID(), null, "Through link");
        assertEquals(
                200,
                sharing(writer, HttpMethod.POST, root, linked, link, String.class)
                        .getStatusCode()
                        .value());
        var own =
                sharing(writer, HttpMethod.GET, root, null, link, Discussion.Batch.class)
                        .getBody()
                        .items()
                        .getFirst();
        assertTrue(own.mine() && own.canDelete());
        assertFalse(own.unread());
        assertEquals(
                200,
                sharing(
                                writer,
                                HttpMethod.DELETE,
                                root + "/" + linked.id(),
                                null,
                                link,
                                String.class)
                        .getStatusCode()
                        .value());
        assertEquals(200, request(owner, HttpMethod.DELETE, path + "/link", null));
        assertEquals(
                404,
                sharing(writer, HttpMethod.GET, root, null, link, String.class)
                        .getStatusCode()
                        .value());
        assertEquals(
                404,
                sharing(writer, HttpMethod.POST, root, linked, link, String.class)
                        .getStatusCode()
                        .value());
    }
}
