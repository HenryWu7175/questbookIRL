package irlquestbook.service;

import static irlquestbook.service.AuthService.Action.*;

import static org.junit.jupiter.api.Assertions.*;

import irlquestbook.model.QuestBook;
import irlquestbook.shared.CloudPage;
import irlquestbook.shared.Profile;

import org.junit.jupiter.api.*;

import java.net.*;
import java.net.http.*;
import java.util.*;
import java.util.concurrent.*;

/** Real loopback handoff with an in-memory API double. No credential can be restored at startup. */
class CloudAccountTest {
    @Test
    void signInDefaultsToStagingAndRespectsLocalAndOfflineOverrides() {
        assertEquals(
                URI.create("https://questbook-staging-492848782511.us-central1.run.app/api/v1/"),
                CloudAccount.configuredClient(null).api);
        assertEquals(
                URI.create("http://127.0.0.1:8080/api/v1/"),
                CloudAccount.configuredClient("http://127.0.0.1:8080").api);
        assertNull(CloudAccount.configuredClient("off"));
        assertNull(CloudAccount.configuredClient(" "));
        assertNull(CloudAccount.configuredClient("http://example.org"));
    }

    @Test
    void pastedLinksStayBoundToTheConfiguredServer() throws Exception {
        var client = new IdentityClient("https://quest.example");
        String token = "a".repeat(43);
        assertEquals(token, client.linkToken("https://quest.example/share.html#" + token));
        assertEquals("questbook://quest.example/page#" + token, client.desktopLink(token));
        assertEquals(token, client.linkToken(client.desktopLink(token)));
        assertThrows(
                IdentityClient.PageUnavailable.class,
                () -> client.linkToken("questbook://other.example/page#" + token));
        for (String link :
                java.util.List.of(
                        "https://other.example/share.html#" + token,
                        "https://quest.example/share.html#" + token + "?extra",
                        "https://quest.example/share.html#short"))
            assertThrows(IdentityClient.PageUnavailable.class, () -> client.linkToken(link));
    }

    final HttpClient http = HttpClient.newHttpClient();
    final BlockingQueue<Runnable> ui = new LinkedBlockingQueue<>();
    final BlockingQueue<String> browser = new LinkedBlockingQueue<>();
    final QuestBook guest = QuestBook.starterBook();
    final UUID first = UUID.randomUUID(), second = UUID.randomUUID();
    String expected;
    boolean revoked;
    final List<CloudPage.Write> writes = new ArrayList<>();
    final IdentityClient client =
            new IdentityClient("http://127.0.0.1:8080") {
                UUID id;

                CloudPage.Snapshot write(CloudPage.Write request) {
                    writes.add(request);
                    return new CloudPage.Snapshot(
                            1L,
                            Map.of(),
                            request.page(),
                            irlquestbook.shared.PageAccess.Role.OWNER);
                }

                void exchange(String code, String verifier) throws Exception {
                    String challenge =
                            Base64.getUrlEncoder()
                                    .withoutPadding()
                                    .encodeToString(
                                            java.security.MessageDigest.getInstance("SHA-256")
                                                    .digest(
                                                            verifier.getBytes(
                                                                    java.nio.charset
                                                                            .StandardCharsets
                                                                            .UTF_8)));
                    assertEquals(expected, challenge);
                    id = code.equals("first") ? first : second;
                }

                Account account() throws Exception {
                    if (revoked) throw new Expired();
                    return new Account(
                            id, "test@example.org", "Reader", Profile.Avatar.STAR, List.of());
                }

                void logout() {
                    id = null;
                }
            };
    final CloudAccount account =
            new CloudAccount(client, AccountService.local(guest), browser::add, ui::add);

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

    void submit(String result) throws Exception {
        tick();
        URI page = URI.create(browser.remove());
        assertEquals("/account/index.html", page.getPath());
        Map<String, String> args = new HashMap<>();
        for (String field : page.getFragment().split("&")) {
            String[] pair = field.split("=", 2);
            args.put(pair[0], pair[1]);
        }
        expected = args.get("challenge");
        assertFalse(args.containsKey("verifier"));
        String callback = "http://127.0.0.1:" + args.get("port") + "/?code=" + result + "&state=";
        assertEquals(
                403,
                http.send(
                                HttpRequest.newBuilder(URI.create(callback + "wrong")).build(),
                                HttpResponse.BodyHandlers.ofString())
                        .statusCode());
        assertEquals(
                200,
                http.send(
                                HttpRequest.newBuilder(URI.create(callback + args.get("state")))
                                        .build(),
                                HttpResponse.BodyHandlers.ofString())
                        .statusCode());
        finish();
    }

    @Test
    void uploadBacksUpOnlyTheSelectedPageAndKeepsItsIdentity(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path folder) throws Exception {
        account.start(SIGN_IN);
        submit("first");
        var page = guest.getPages().getFirst();
        guest.addPage().setName("Private");
        var before = BookData.capture(guest);
        var pages = new CloudPages(account, client, Runnable::run, Runnable::run, folder);
        var results = new ArrayList<CloudPage.Snapshot>();
        pages.upload(page, results::add, Assertions::fail);
        pages.upload(page, results::add, Assertions::fail);
        assertEquals(2, writes.size());
        assertEquals(writes.getFirst(), writes.getLast());
        assertEquals(0L, writes.getFirst().expectedRevision());
        var document = results.getFirst().page();
        assertEquals(page.getId(), document.id());
        java.nio.file.Path file;
        try (var backups = java.nio.file.Files.list(folder)) {
            file = backups.findFirst().orElseThrow();
        }
        var backup = new JsonPersistence(file).load().orElseThrow();
        assertEquals(1, backup.getPages().size());
        assertEquals(document, CloudPages.capture(backup.getPages().getFirst(), Map.of()));
        var draft = CloudPages.draft(document).getPages().getFirst();
        draft.setName("Cloud only");
        var assignments = Map.of(draft.getQuests().getFirst().getId(), first);
        pages.save(CloudPages.capture(draft, assignments), 1L, results::add, Assertions::fail);
        assertEquals(1L, writes.getLast().expectedRevision());
        assertEquals(first, writes.getLast().page().quests().getFirst().assignedTo());
        assertEquals(before, BookData.capture(guest));
        var blocked = new CloudPages(account, client, Runnable::run, Runnable::run, file);
        var errors = new ArrayList<String>();
        blocked.upload(page, results::add, errors::add);
        assertTrue(errors.getFirst().contains("Backup failed"));
        assertEquals(3, writes.size());
    }

    @Test
    void switchingRequiresAnotherBrowserFlowAndKeepsGuestSeparate() throws Exception {
        var before = account.profile(Optional.empty());
        account.start(SIGN_IN);
        submit("first");
        assertEquals(first, account.currentUser().orElseThrow());
        account.start(SIGN_OUT);
        finish();
        assertEquals(before, account.profile(account.currentUser()));
        account.start(SIGN_IN);
        submit("second");
        assertEquals(second, account.currentUser().orElseThrow());
        assertThrows(IllegalStateException.class, () -> account.profile(Optional.of(first)));
        assertEquals(before, AccountService.local(guest).profile(Optional.empty()));
    }

    @Test
    void verificationAndCancellationNeverSignIn() throws Exception {
        account.start(REGISTER);
        submit("VERIFY");
        assertTrue(account.message().contains("Verify"));
        account.start(SIGN_IN);
        tick();
        account.cancel();
        finish();
        assertTrue(account.currentUser().isEmpty());
    }

    @Test
    void remoteRevocationDropsProfile() throws Exception {
        account.start(SIGN_IN);
        submit("first");
        revoked = true;
        account.refresh(true);
        tick();
        assertTrue(account.currentUser().isEmpty());
    }

    @Test
    void refusesInsecureRemoteBackend() {
        assertThrows(
                IllegalArgumentException.class, () -> new IdentityClient("http://example.org"));
    }
}
