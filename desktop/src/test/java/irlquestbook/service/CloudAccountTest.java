package irlquestbook.service;

import static irlquestbook.service.AuthService.Action.*;

import static org.junit.jupiter.api.Assertions.*;

import irlquestbook.model.QuestBook;

import org.junit.jupiter.api.*;

import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

/** Exercise actual loopback callbacks with simulated Identity Platform responses. */
class CloudAccountTest {
    final HttpClient http = HttpClient.newHttpClient();
    final BlockingQueue<Runnable> ui = new LinkedBlockingQueue<>();
    final BlockingQueue<String> browser = new LinkedBlockingQueue<>();
    final QuestBook guest = QuestBook.starterBook();
    final UUID first = UUID.randomUUID(), second = UUID.randomUUID();
    final IdentityClient client =
            new IdentityClient("test-project", "apiKey", "", "", "http://127.0.0.1:8080") {
                Session refresh(String token) {
                    if (token.equals("expired")) throw new IllegalArgumentException();
                    if (token.equals("short"))
                        return new Session(
                                first,
                                "first@example.org",
                                "expired",
                                Instant.now().plusSeconds(30));
                    return new Session(
                            token.equals("first") ? first : second,
                            token + "@example.org",
                            token,
                            Instant.now().plusSeconds(3600));
                }
            };
    String saved;
    final SessionVault vault =
            new SessionVault() {
                public String read() {
                    return saved;
                }

                public void save(String token) {
                    saved = token;
                }

                public void clear() {
                    saved = null;
                }
            };
    final CloudAccount account =
            new CloudAccount(client, vault, AccountService.local(guest), browser::add, ui::add);

    @AfterEach
    void close() {
        account.close();
    }

    void tick() throws Exception {
        var event = ui.poll(5, TimeUnit.SECONDS);
        assertNotNull(event);
        event.run();
    }

    void finish() throws Exception {
        while (account.busy()) tick();
    }

    int post(URI page, String token, String origin) throws Exception {
        return http.send(
                        HttpRequest.newBuilder(page.resolve("/finish"))
                                .header("Origin", origin)
                                .header("X-QuestBook", page.getPath().substring(1))
                                .POST(HttpRequest.BodyPublishers.ofString(token))
                                .build(),
                        HttpResponse.BodyHandlers.ofString())
                .statusCode();
    }

    void submit(String result) throws Exception {
        tick();
        URI page = URI.create(browser.remove());
        var doc =
                http.send(
                        HttpRequest.newBuilder(page).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, doc.statusCode());
        assertFalse(doc.body().contains("__NONCE__"));
        assertEquals(403, post(page, result, "https://invalid.example"));
        assertEquals(200, post(page, result, "http://" + page.getAuthority()));
        finish();
    }

    @Test
    void switchAccountsWithoutExposingGuestOrPreviousProfile() throws Exception {
        var before = account.profile(Optional.empty());
        account.start(SIGN_IN, true);
        submit("first");
        assertEquals(first, account.currentUser().orElseThrow());
        assertEquals("first", saved);
        account.start(SIGN_OUT);
        finish();
        assertNull(saved);
        assertEquals(before, account.profile(account.currentUser()));
        account.start(SIGN_IN);
        submit("second");
        assertEquals(second, account.currentUser().orElseThrow());
        assertThrows(IllegalStateException.class, () -> account.profile(Optional.of(first)));
        assertNull(saved);
        assertEquals(before, AccountService.local(guest).profile(Optional.empty()));
    }

    @Test
    void recoveryVerificationAndCancellationDoNotCreateSessions() throws Exception {
        account.start(RECOVER);
        submit("RESET");
        assertTrue(account.message().contains("inbox"));
        account.start(REGISTER);
        submit("VERIFY");
        assertTrue(account.message().contains("Verify"));
        account.start(SIGN_IN);
        tick();
        account.cancel();
        finish();
        assertTrue(account.currentUser().isEmpty());
        assertNull(saved);
    }

    @Test
    void failedRenewalDropsTheSignedInProfile() throws Exception {
        account.start(SIGN_IN);
        submit("short");
        assertEquals(first, account.currentUser().orElseThrow());
        tick();
        finish();
        assertTrue(account.currentUser().isEmpty());
        assertTrue(account.message().contains("expired"));
        assertNull(saved);
    }

    @Test
    void resumeOnlyAfterRevalidation() throws Exception {
        saved = "expired";
        account.start(RESTORE);
        finish();
        assertTrue(account.currentUser().isEmpty());
        saved = "first";
        account.start(RESTORE);
        finish();
        assertEquals(first, account.currentUser().orElseThrow());
    }

    @Test
    void googleUsesStateAndPkceOnAnEphemeralLoopbackPort() throws Exception {
        try (var login = new BrowserLogin(GOOGLE, "key")) {
            String url = login.googleUrl("desktop");
            assertFalse(url.contains(login.verifier));
            assertTrue(url.contains("code_challenge_method=S256"));
            assertEquals(
                    403,
                    http.send(
                                    HttpRequest.newBuilder(
                                                    URI.create(
                                                            login.origin
                                                                    + "/?code=test&state=wrong"))
                                            .build(),
                                    HttpResponse.BodyHandlers.ofString())
                            .statusCode());
            http.send(
                    HttpRequest.newBuilder(
                                    URI.create(login.origin + "/?code=test&state=" + login.state))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals("test", login.await());
        }
    }

    @Test
    void refusesInsecureRemoteBackend() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new IdentityClient("test-project", "key", "", "", "http://example.org"));
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledOnOs({
        org.junit.jupiter.api.condition.OS.WINDOWS,
        org.junit.jupiter.api.condition.OS.MAC
    })
    void nativeStoreRoundTrip() throws Exception {
        var store = SessionVault.open("test-" + UUID.randomUUID());
        try {
            store.save("fixture-token");
            assertEquals("fixture-token", store.read());
            if (store instanceof SessionVault.Windows windows)
                assertFalse(Files.readString(windows.path).contains("fixture-token"));
        } finally {
            store.clear();
        }
    }
}
