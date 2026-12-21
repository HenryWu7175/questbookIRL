package irlquestbook.backend;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.core.env.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.resource.authentication.*;
import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;
import org.springframework.security.web.SecurityFilterChain;

import java.time.Instant;
import java.util.*;

/** Stateless bearer authentication. Guest books never need an API session. */
@Configuration
class IdentitySecurity {
    static final String KEYS =
            "https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com";

    @Bean
    JwtDecoder identityDecoder(@Value("${QUESTBOOK_PROJECT_ID:}") String project) {
        if (project.isBlank())
            return token -> {
                throw new BadJwtException("Accounts disabled");
            };
        var decoder = NimbusJwtDecoder.withJwkSetUri(KEYS).build();
        decoder.setJwtValidator(validator(project));
        return decoder;
    }

    @Bean
    SecurityFilterChain api(
            HttpSecurity http, Environment environment, JwtDecoder decoder, JdbcTemplate db)
            throws Exception {
        boolean local = environment.acceptsProfiles(Profiles.of("local"));
        // No cookies or ambient credentials. Authenticated clients supply an Authorization header.
        http.csrf(csrf -> csrf.disable())
                .sessionManagement(
                        session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable())
                .authorizeHttpRequests(
                        routes -> {
                            routes.requestMatchers(
                                            "/api/v1/health",
                                            "/error",
                                            "/share.html",
                                            "/share.js",
                                            "/api/v1/shared")
                                    .permitAll();
                            if (local)
                                routes.requestMatchers("/api/v1/pages", "/api/v1/pages/**")
                                        .permitAll();
                            routes.requestMatchers(
                                            "/account/**", "/api/v1/portal", "/api/v1/exchange")
                                    .permitAll();
                            routes.requestMatchers("/api/v1/auth/**", "/api/v1/me", "/api/v1/me/**")
                                    .authenticated();
                            routes.anyRequest().denyAll();
                        });
        org.springframework.security.web.AuthenticationEntryPoint unauthorized =
                (request, response, error) -> {
                    response.setStatus(401);
                    response.setContentType("application/json");
                    response.getWriter()
                            .write(
                                    "{\"code\":\"UNAUTHORIZED\",\"message\":\"Sign in with a"
                                            + " verified account.\"}");
                };
        http.exceptionHandling(errors -> errors.authenticationEntryPoint(unauthorized));
        var provider = new ProviderManager(new JwtAuthenticationProvider(decoder));
        var sessions =
                new ProviderManager(
                        new OpaqueTokenAuthenticationProvider(
                                token -> {
                                    var matches =
                                            db.query(
                                                    """
SELECT account_id,id FROM account_sessions WHERE digest=? AND expires_at>now()
""",
                                                    (r, i) ->
                                                            new DefaultOAuth2AuthenticatedPrincipal(
                                                                    Map.of(
                                                                            "sub",
                                                                            r.getString(1),
                                                                            "session",
                                                                            r.getString(2)),
                                                                    List.of()),
                                                    Authenticator.digest(token));
                                    if (matches.isEmpty())
                                        throw new BadOpaqueTokenException("Sign in again");
                                    return matches.getFirst();
                                }));
        http.oauth2ResourceServer(
                resource ->
                        resource.authenticationEntryPoint(unauthorized)
                                .authenticationManagerResolver(
                                        request ->
                                                request.getServletPath().startsWith("/api/v1/auth/")
                                                        ? provider
                                                        : sessions));
        return http.build();
    }

    /** Require a verified, single-project identity and reject missing or expired timestamps. */
    static OAuth2TokenValidator<Jwt> validator(String project) {
        return jwt -> {
            Instant now = Instant.now();
            if (("https://securetoken.google.com/" + project)
                            .equals(String.valueOf(jwt.getClaims().get("iss")))
                    && List.of(project).equals(jwt.getAudience())
                    && jwt.getSubject() != null
                    && !jwt.getSubject().isBlank()
                    && jwt.getSubject().length() <= 128
                    && jwt.getHeaders().get("kid") instanceof String kid
                    && !kid.isBlank()
                    && jwt.getExpiresAt() != null
                    && jwt.getExpiresAt().isAfter(now)
                    && jwt.getIssuedAt() != null
                    && !jwt.getIssuedAt().isAfter(now)
                    && jwt.getClaim("auth_time") instanceof Number time
                    && time.longValue() > 0
                    && time.longValue() <= now.getEpochSecond()
                    && Boolean.TRUE.equals(jwt.getClaim("email_verified"))
                    && jwt.getClaim("email") instanceof String email
                    && !email.isBlank()
                    && jwt.getClaim("firebase") instanceof Map<?, ?> firebase
                    && !firebase.containsKey("tenant")
                    && "password".equals(firebase.get("sign_in_provider")))
                return OAuth2TokenValidatorResult.success();
            return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
        };
    }
}
