package irlquestbook.service;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.google.gson.*;

import java.io.*;
import java.net.*;
import java.net.http.*;
import java.time.*;
import java.util.*;

/**
 * Exchange provider credentials over HTTPS. Only the Identity Platform ID token goes to QuestBook.
 */
class IdentityClient {
    final String project, key, client;
    private final String secret;
    private final URI api;
    private final HttpClient http =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    IdentityClient(String project, String key, String client, String secret, String api) {
        this.project = project;
        this.key = key;
        this.client = client;
        this.secret = secret;
        this.api = URI.create(api).resolve("/api/v1/me");
        if (!project.matches("[a-z][a-z0-9-]{4,28}[a-z0-9]")
                || !key.matches("[A-Za-z0-9_-]+")
                || this.api.getHost() == null
                || this.api.getUserInfo() != null
                || !("https".equals(this.api.getScheme())
                        || "http".equals(this.api.getScheme())
                                && "127.0.0.1".equals(this.api.getHost())))
            throw new IllegalArgumentException("Invalid account configuration");
    }

    static String url(String value) {
        return URLEncoder.encode(value, UTF_8);
    }

    private static HttpRequest post(String endpoint, String type, String body) {
        return HttpRequest.newBuilder(URI.create(endpoint))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", type)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
    }

    private JsonObject send(HttpRequest request) throws IOException, InterruptedException {
        var response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) throw new IOException("Authentication failed");
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }

    String google(BrowserLogin browser, String code) throws Exception {
        var tokens =
                send(
                        post(
                                "https://oauth2.googleapis.com/token",
                                "application/x-www-form-urlencoded",
                                "grant_type=authorization_code&code="
                                        + url(code)
                                        + "&client_id="
                                        + url(client)
                                        + (secret.isBlank() ? "" : "&client_secret=" + url(secret))
                                        + "&redirect_uri="
                                        + url(browser.origin + "/")
                                        + "&code_verifier="
                                        + browser.verifier));
        String body =
                new Gson()
                        .toJson(
                                Map.of(
                                        "postBody",
                                        "id_token="
                                                + url(tokens.get("id_token").getAsString())
                                                + "&providerId=google.com",
                                        "requestUri",
                                        "http://localhost",
                                        "returnSecureToken",
                                        true));
        return send(post(
                        "https://identitytoolkit.googleapis.com/v1/accounts:signInWithIdp?key="
                                + key,
                        "application/json",
                        body))
                .get("refreshToken")
                .getAsString();
    }

    record Session(UUID id, String email, String refresh, Instant expires) {
        public String toString() {
            return "Session[redacted]";
        }
    }

    /**
     * Recheck server authorization after every refresh, including when restoring a saved session.
     */
    Session refresh(String credential) throws Exception {
        var tokens =
                send(
                        post(
                                "https://securetoken.googleapis.com/v1/token?key=" + key,
                                "application/x-www-form-urlencoded",
                                "grant_type=refresh_token&refresh_token=" + url(credential)));
        var expires = Instant.now().plusSeconds(tokens.get("expires_in").getAsLong());
        var me =
                send(
                        HttpRequest.newBuilder(api)
                                .timeout(Duration.ofSeconds(20))
                                .header(
                                        "Authorization",
                                        "Bearer " + tokens.get("id_token").getAsString())
                                .build());
        return new Session(
                UUID.fromString(me.get("id").getAsString()),
                me.get("email").getAsString(),
                tokens.get("refresh_token").getAsString(),
                expires);
    }
}
