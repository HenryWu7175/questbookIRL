package irlquestbook.backend;

import static org.junit.jupiter.api.Assertions.*;

import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.*;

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
                        .claim("firebase", Map.of("sign_in_provider", "password"))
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

    @Test
    void verifiedIdentitySurvivesEmailChangesWithoutMergingAccounts() throws Exception {
        var first = me(token("one", "a@example.com", "test-project", true, 300));
        assertEquals(HttpStatus.OK, first.getStatusCode());
        var id = first.getBody().get("id");
        assertNotNull(id);
        assertEquals(
                id,
                me(token("one", "b@example.com", "test-project", true, 300)).getBody().get("id"));
        assertNotEquals(
                id,
                me(token("two", "a@example.com", "test-project", true, 300)).getBody().get("id"));
    }

    @Test
    void rejectInvalidUnverifiedExpiredAndForeignTokens() throws Exception {
        assertEquals(HttpStatus.UNAUTHORIZED, me(null).getStatusCode());
        String valid = token("one", "a@example.com", "test-project", true, 300);
        for (String invalid :
                List.of(
                        "broken",
                        valid + "abcd",
                        token("one", "a@example.com", "test-project", false, 300),
                        token("one", "a@example.com", "test-project", true, -1),
                        token("one", "a@example.com", "foreign", true, 300)))
            assertEquals(HttpStatus.UNAUTHORIZED, me(invalid).getStatusCode());
        var headers = new HttpHeaders();
        headers.setBearerAuth(valid);
        assertEquals(
                HttpStatus.FORBIDDEN,
                http.exchange(
                                "/api/v1/pages",
                                HttpMethod.GET,
                                new HttpEntity<>(headers),
                                String.class)
                        .getStatusCode());
    }
}
