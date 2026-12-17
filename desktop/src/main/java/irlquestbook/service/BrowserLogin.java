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

    BrowserLogin(Action action, String key) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 4);
        origin = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext(
                "/",
                request -> {
                    try (request) {
                        if (!origin.substring(7)
                                        .equals(request.getRequestHeaders().getFirst("Host"))
                                || result.isDone()) {
                            reply(request, 403, "Expired request.");
                            return;
                        }
                        String path = request.getRequestURI().getRawPath();
                        boolean get = request.getRequestMethod().equals("GET");
                        if (action == Action.GOOGLE && get && path.equals("/")) {
                            Map<String, String> query = new HashMap<>();
                            for (String pair :
                                    Objects.toString(request.getRequestURI().getRawQuery(), "")
                                            .split("&")) {
                                String[] parts = pair.split("=", 2);
                                if (parts.length == 2)
                                    query.put(parts[0], URLDecoder.decode(parts[1], UTF_8));
                            }
                            if (state.equals(query.get("state"))) {
                                String code = query.getOrDefault("code", "");
                                reply(
                                        request,
                                        200,
                                        code.isBlank()
                                                ? "Sign-in cancelled."
                                                : "Return to QuestBook to check your account.");
                                result.complete(code);
                                return;
                            }
                        } else if (action != Action.GOOGLE && get && path.equals("/" + state)) {
                            String title =
                                    switch (action) {
                                        case REGISTER -> "Create account";
                                        case RECOVER -> "Reset password";
                                        default -> "Sign in";
                                    };
                            try (var html = BrowserLogin.class.getResourceAsStream("/auth.html")) {
                                reply(
                                        request,
                                        200,
                                        new String(html.readAllBytes(), UTF_8)
                                                .replace("__TITLE__", title)
                                                .replace("__NONCE__", state)
                                                .replace("__KEY__", key)
                                                .replace("__ACTION__", action.name()));
                            }
                            return;
                        } else if (action != Action.GOOGLE
                                && path.equals("/finish")
                                && request.getRequestMethod().equals("POST")
                                && origin.equals(request.getRequestHeaders().getFirst("Origin"))
                                && state.equals(
                                        request.getRequestHeaders().getFirst("X-QuestBook"))) {
                            byte[] bytes = request.getRequestBody().readNBytes(8193);
                            if (bytes.length > 0 && bytes.length <= 8192) {
                                reply(request, 200, "OK");
                                result.complete(new String(bytes, UTF_8));
                                return;
                            }
                        }
                        reply(request, 403, "Invalid request.");
                    }
                });
        server.start();
    }

    private void reply(HttpExchange request, int status, String text) throws IOException {
        var headers = request.getResponseHeaders();
        headers.set("Cache-Control", "no-store");
        headers.set("Content-Type", "text/html; charset=utf-8");
        headers.set("Referrer-Policy", "no-referrer");
        headers.set(
                "Content-Security-Policy",
                "default-src 'none'; frame-ancestors 'none'; form-action 'none'; base-uri 'none';"
                    + " style-src 'unsafe-inline'; script-src 'nonce-"
                        + state
                        + "'; connect-src 'self' https://identitytoolkit.googleapis.com");
        byte[] bytes = text.getBytes(UTF_8);
        request.sendResponseHeaders(status, bytes.length);
        request.getResponseBody().write(bytes);
        request.getResponseBody().close();
    }

    /** A new verifier is generated for each authorization code and never sent to the browser. */
    String googleUrl(String client) throws GeneralSecurityException {
        String challenge =
                encode(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(UTF_8)));
        return "https://accounts.google.com/o/oauth2/v2/auth?response_type=code&scope=openid%20email&prompt=select_account"
                   + "&client_id="
                + URLEncoder.encode(client, UTF_8)
                + "&redirect_uri="
                + URLEncoder.encode(origin + "/", UTF_8)
                + "&state="
                + state
                + "&code_challenge_method=S256&code_challenge="
                + challenge;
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
