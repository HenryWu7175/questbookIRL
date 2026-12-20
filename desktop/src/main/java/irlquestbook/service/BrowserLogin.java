package irlquestbook.service;

import static irlquestbook.service.AuthService.Action;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.sun.net.httpserver.*;

import java.io.*;
import java.net.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;

/** Short-lived IPv4 loopback listener shared by Windows and macOS system browsers. */
final class BrowserLogin implements AutoCloseable {
    private final HttpServer server;
    final String origin;
    final String state = random();
    final String verifier = random();
    private final CompletableFuture<String> result = new CompletableFuture<>();

    BrowserLogin() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 4);
        origin = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext(
                "/",
                request -> {
                    try (request) {
                        if (!origin.substring(7)
                                        .equals(request.getRequestHeaders().getFirst("Host"))
                                || !"GET".equals(request.getRequestMethod())
                                || !"/".equals(request.getRequestURI().getPath())
                                || result.isDone()) {
                            reply(request, 403, "Expired request.");
                            return;
                        }
                        Map<String, String> query = new HashMap<>();
                        for (String pair :
                                Objects.toString(request.getRequestURI().getRawQuery(), "")
                                        .split("&")) {
                            String[] parts = pair.split("=", 2);
                            if (parts.length == 2)
                                query.put(parts[0], URLDecoder.decode(parts[1], UTF_8));
                        }
                        String code = query.getOrDefault("code", "");
                        if (!state.equals(query.get("state"))
                                || !code.matches("[a-zA-Z0-9_-]{1,64}")) {
                            reply(request, 403, "Invalid request.");
                            return;
                        }
                        reply(
                                request,
                                200,
                                code.equals("VERIFY")
                                        ? "Check your email. Verify it, then sign in from QuestBook"
                                                + " to complete authenticator setup."
                                        : "Return to QuestBook. You can close this tab.");
                        result.complete(code);
                    }
                });
        server.start();
    }

    private void reply(HttpExchange response, int status, String text) throws IOException {
        response.getResponseHeaders().set("Cache-Control", "no-store");
        response.getResponseHeaders().set("Referrer-Policy", "no-referrer");
        response.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
        byte[] data = text.getBytes(UTF_8);
        response.sendResponseHeaders(status, data.length);
        response.getResponseBody().write(data);
        response.getResponseBody().close();
    }

    /** Only the SHA-256 challenge travels to the browser. The verifier stays on this device. */
    String portal(URI api, Action action, String proof) throws GeneralSecurityException {
        String challenge =
                encode(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(UTF_8)));
        return api.resolve("/account/index.html")
                + "#action="
                + action
                + "&state="
                + state
                + "&port="
                + server.getAddress().getPort()
                + "&challenge="
                + challenge
                + (proof == null ? "" : "&proof=" + URLEncoder.encode(proof, UTF_8));
    }

    String await() throws Exception {
        return result.get(5, TimeUnit.MINUTES);
    }

    void cancel() {
        result.cancel(false);
    }

    private static String random() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return encode(bytes);
    }

    private static String encode(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public void close() {
        server.stop(0);
    }
}
