package irlquestbook.service;

import com.google.gson.*;

import irlquestbook.shared.CloudPage.*;
import irlquestbook.shared.Discussion;
import irlquestbook.shared.Profile;
import irlquestbook.shared.Sharing.*;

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
        return send(path, method, body, null);
    }

    private String send(String path, String method, Object body, String link) throws Exception {
        return send(path, method, body, link, null);
    }

    private String send(String path, String method, Object body, String link, Snapshot previous)
            throws Exception {
        var request = HttpRequest.newBuilder(api.resolve(path)).timeout(Duration.ofSeconds(20));
        if (previous != null && previous.progress() != null)
            request.header(
                    "X-QuestBook-Version",
                    previous.revision()
                            + ":"
                            + previous.progress().xp()
                            + ":"
                            + previous.role()
                            + (previous.progress().unreadComments() == null
                                    ? ""
                                    : ":" + previous.progress().unreadComments()));
        if (link != null) request.header("X-Page-Link", linkToken(link));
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
        if ((path.startsWith("me/pages")
                        || path.startsWith("me/invitations")
                        || path.equals("shared"))
                && (response.statusCode() == 403 || response.statusCode() == 404))
            throw new PageUnavailable();
        if (response.statusCode() == 409) throw new PageConflict();
        if (response.statusCode() == 400 || response.statusCode() == 413) throw new InvalidPage();
        if (response.statusCode() / 100 != 2) throw new IOException("Account request failed");
        return response.body();
    }

    /** A desktop link is pasted into Open link. Older browser links still resolve here. */
    String desktopLink(String token) {
        return "questbook://" + api.getRawAuthority() + "/page#" + token;
    }

    /** Only send the capability to the configured API, never to a pasted destination. */
    String linkToken(String url) throws PageUnavailable {
        String prefix =
                url.startsWith("questbook://")
                        ? desktopLink("")
                        : api.resolve("/share.html#").toString();
        if (!url.startsWith(prefix) || !url.substring(prefix.length()).matches("[A-Za-z0-9_-]{43}"))
            throw new PageUnavailable();
        return url.substring(prefix.length());
    }

    /** Transport failures can happen after commit. Reuse the same receipt ID exactly once. */
    Snapshot operate(UUID page, Operation operation, String link) throws Exception {
        String path = "me/pages/" + page + "/operations";
        try {
            return gson.fromJson(send(path, "POST", operation, link), Snapshot.class);
        } catch (Expired | PageUnavailable | PageConflict | InvalidPage rejected) {
            throw rejected;
        } catch (IOException uncertain) {
            return gson.fromJson(send(path, "POST", operation, link), Snapshot.class);
        }
    }

    Changes changes(Snapshot previous, String link) throws Exception {
        if (!previous.collaboration()) return new Changes(poll(previous, link), List.of(), false);
        String body =
                send(
                        "me/pages/"
                                + previous.page().id()
                                + "/changes?after="
                                + previous.revision(),
                        "GET",
                        null,
                        link,
                        previous);
        return body.isEmpty()
                ? new Changes(previous, List.of(), false)
                : gson.fromJson(body, Changes.class);
    }

    Discussion.Batch comments(UUID page, UUID quest, long before, String link) throws Exception {
        var path =
                "me/pages/"
                        + page
                        + "/comments?before="
                        + before
                        + (quest == null ? "" : "&quest=" + quest);
        return gson.fromJson(send(path, "GET", null, link), Discussion.Batch.class);
    }

    void postComment(UUID page, Discussion.Post post, String link) throws Exception {
        send("me/pages/" + page + "/comments", "POST", post, link);
    }

    void deleteComment(UUID page, UUID comment, String link) throws Exception {
        send("me/pages/" + page + "/comments/" + comment, "DELETE", null, link);
    }

    void markRead(UUID page, Discussion.Seen seen, String link) throws Exception {
        send("me/pages/" + page + "/comments/read", "POST", seen, link);
    }

    Snapshot progress(UUID id, Command command, String url) throws Exception {
        return gson.fromJson(
                send("me/pages/" + id + "/progress", "POST", command, url), Snapshot.class);
    }

    Snapshot poll(Snapshot previous, String url) throws Exception {
        String body =
                url == null
                        ? send("me/pages/" + previous.page().id(), "GET", null, null, previous)
                        : send("shared", "POST", null, url, previous);
        return body.isEmpty() ? previous : gson.fromJson(body, Snapshot.class);
    }

    Snapshot linked(String url, Write update) throws Exception {
        return gson.fromJson(
                update == null
                        ? send("shared", "POST", null, url)
                        : send("me/pages/" + update.page().id(), "PUT", update, url),
                Snapshot.class);
    }

    Access sharing(UUID id) throws Exception {
        return gson.fromJson(send("me/pages/" + id + "/sharing", "GET", null), Access.class);
    }

    String generate(UUID id, LinkRequest request) throws Exception {
        var secret = gson.fromJson(send("me/pages/" + id + "/link", "PUT", request), Secret.class);
        return desktopLink(secret.token());
    }

    List<Invitation> inbox() throws Exception {
        return List.of(gson.fromJson(send("me/invitations", "GET", null), Invitation[].class));
    }

    void respond(UUID id, boolean accept) throws Exception {
        send("me/invitations/" + id + (accept ? "/accept" : ""), accept ? "POST" : "DELETE", null);
    }

    void manage(UUID id, String path, String method, Object input) throws Exception {
        send("me/pages/" + id + "/" + path, method, input);
    }

    static final class PageUnavailable extends IOException {}

    void sidebar(UUID id, Sidebar sidebar) throws Exception {
        send("me/pages/" + id + "/sidebar", "PUT", sidebar);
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
