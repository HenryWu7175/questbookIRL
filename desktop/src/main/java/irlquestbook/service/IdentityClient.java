package irlquestbook.service;

import com.google.gson.*;

import irlquestbook.shared.CloudPage.*;
import irlquestbook.shared.Profile;

import java.io.*;
import java.net.*;
import java.net.http.*;
import java.time.Duration;
import java.util.*;

/** Only the first-party API receives the short-lived desktop authorization code and session. */
class IdentityClient {
    final URI api;
    private final HttpClient http =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final Gson gson = new Gson();
    private String token;

    IdentityClient(String url) {
        api = URI.create(url).resolve("/api/v1/");
        if (api.getHost() == null
                || api.getUserInfo() != null
                || !("https".equals(api.getScheme())
                        || "http".equals(api.getScheme()) && "127.0.0.1".equals(api.getHost())))
            throw new IllegalArgumentException("Invalid account API");
    }

    record Device(UUID id, String name, String created, String expires, boolean current) {}

    record Account(
            UUID id, String email, String name, Profile.Avatar avatar, List<Device> devices) {}

    static final class Expired extends IOException {}

    static final class PageConflict extends IOException {}

    static final class InvalidPage extends IOException {}

    private String send(String path, String method, Object body) throws Exception {
        var request = HttpRequest.newBuilder(api.resolve(path)).timeout(Duration.ofSeconds(20));
        if (token != null) request.header("Authorization", "Bearer " + token);
        if (body != null) request.header("Content-Type", "application/json");
        var response =
                http.send(
                        request.method(
                                        method,
                                        body == null
                                                ? HttpRequest.BodyPublishers.noBody()
                                                : HttpRequest.BodyPublishers.ofString(
                                                        gson.toJson(body)))
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 401) throw new Expired();
        if (response.statusCode() == 409) throw new PageConflict();
        if (response.statusCode() == 400 || response.statusCode() == 413) throw new InvalidPage();
        if (response.statusCode() / 100 != 2) throw new IOException("Account request failed");
        return response.body();
    }

    List<Summary> pages() throws Exception {
        return List.of(gson.fromJson(send("me/pages", "GET", null), Summary[].class));
    }

    Snapshot page(UUID id) throws Exception {
        return gson.fromJson(send("me/pages/" + id, "GET", null), Snapshot.class);
    }

    Snapshot write(Write write) throws Exception {
        return gson.fromJson(send("me/pages/" + write.page().id(), "PUT", write), Snapshot.class);
    }

    void exchange(String code, String verifier) throws Exception {
        String device = System.getProperty("os.name").replaceAll("[^a-zA-Z0-9 ._-]", "_");
        String body =
                send(
                        "exchange",
                        "POST",
                        Map.of("code", code, "verifier", verifier, "device", device));
        token = JsonParser.parseString(body).getAsJsonObject().get("token").getAsString();
    }

    String intent(AuthService.Action action) throws Exception {
        return JsonParser.parseString(send("me/intent/" + action, "POST", null))
                .getAsJsonObject()
                .get("proof")
                .getAsString();
    }

    Account account() throws Exception {
        return gson.fromJson(send("me", "GET", null), Account.class);
    }

    Account edit(String name, Profile.Avatar avatar) throws Exception {
        return gson.fromJson(
                send("me", "PUT", Map.of("name", name, "avatar", avatar)), Account.class);
    }

    void revoke(UUID id) throws Exception {
        send("me/devices/" + id, "DELETE", null);
    }

    void logout() throws Exception {
        try {
            if (token != null) send("me/session", "DELETE", null);
        } finally {
            forget();
        }
    }

    void forget() {
        token = null;
    }
}
