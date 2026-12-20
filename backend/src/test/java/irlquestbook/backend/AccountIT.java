package irlquestbook.backend;

import static org.junit.jupiter.api.Assertions.*;

import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.*;

import irlquestbook.shared.CloudPage;
import irlquestbook.shared.CloudPage.*;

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

/** Run the HTTP security chain with ephemeral signing keys and a private PostgreSQL instance. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AccountIT {
    @Container
    static final PostgreSQLContainer<?> db = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry props) {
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
                                            lastSeed, Instant.now().getEpochSecond() / 30),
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

    private String enroll(String jwt) {
        var start = post("auth/start", jwt, Map.of());
        assertEquals(HttpStatus.OK, start.getStatusCode());
        byte[] seed =
                new org.apache.commons.codec.binary.Base32()
                        .decode((String) start.getBody().get("key"));
        lastSeed = seed;
        String code = Authenticator.code(seed, Instant.now().getEpochSecond() / 30 - 1);
        var result = post("auth/confirm", jwt, attempt(code, true));
        assertEquals(HttpStatus.OK, result.getStatusCode());
        return exchange((String) result.getBody().get("code"));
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
        String first = Authenticator.code(seed, Instant.now().getEpochSecond() / 30 - 1);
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
        String second = Authenticator.code(seed, Instant.now().getEpochSecond() / 30);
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
        String code = Authenticator.code(lastSeed, Instant.now().getEpochSecond() / 30);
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
}
