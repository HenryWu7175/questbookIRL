package irlquestbook.service;

import com.google.gson.GsonBuilder;

import irlquestbook.shared.Profile;

import javafx.application.Platform;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** One in-memory device session. No saved credential can skip the next TOTP challenge. */
public final class CloudAccount implements AuthService, AccountService, AutoCloseable {
    private final IdentityClient client;
    private final AccountService guest;
    private final CloudPages pages;
    private final Consumer<String> open;
    private final Consumer<Runnable> dispatch;
    private final ScheduledExecutorService worker =
            Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().factory());
    private IdentityClient.Account active;
    private BrowserLogin waiting;
    private String message = "";
    private boolean busy, closed, checking;
    private Runnable listener;

    public static CloudAccount configured(AccountService guest, Consumer<String> open) {
        IdentityClient client = configuredClient(System.getenv("QUESTBOOK_API_URL"));
        return client == null ? null : new CloudAccount(client, guest, open, Platform::runLater);
    }

    /** Use staging by default. An invalid override must never redirect local tests to staging. */
    static IdentityClient configuredClient(String url) {
        if (url == null) url = "https://questbook-staging-492848782511.us-central1.run.app";
        if (url.isBlank() || "off".equalsIgnoreCase(url)) return null;
        try {
            return new IdentityClient(url);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    CloudAccount(
            IdentityClient client,
            AccountService guest,
            Consumer<String> open,
            Consumer<Runnable> dispatch) {
        this.client = client;
        this.guest = guest;
        this.pages =
                new CloudPages(
                        this,
                        client,
                        worker,
                        dispatch,
                        Path.of(
                                System.getProperty("user.home"),
                                ".irlquestbook",
                                "upload-backups"));
        this.open = open;
        this.dispatch = dispatch;
        worker.scheduleWithFixedDelay(
                () ->
                        dispatch.accept(
                                () -> {
                                    if (active != null && !busy && !closed) refresh(true);
                                }),
                30,
                30,
                TimeUnit.SECONDS);
    }

    public Optional<UUID> currentUser() {
        return Optional.ofNullable(active).map(IdentityClient.Account::id);
    }

    public CloudPages pages() {
        return pages;
    }

    public Profile profile(Optional<UUID> user) {
        if (user.isEmpty()) return guest.profile(user);
        if (!currentUser().equals(user)) throw new IllegalStateException("Account changed");
        return new Profile(active.name(), active.avatar(), 0, 0, 0, 0);
    }

    public String email() {
        return active == null ? "" : active.email();
    }

    public record Device(UUID id, String name, String created, String expires, boolean current) {}

    public List<Device> devices() {
        if (active == null) return List.of();
        return active.devices().stream()
                .map(d -> new Device(d.id(), d.name(), d.created(), d.expires(), d.current()))
                .toList();
    }

    public boolean available(Action action) {
        return !busy
                && !closed
                && ((active == null) == (action == Action.SIGN_IN || action == Action.REGISTER));
    }

    public boolean busy() {
        return busy;
    }

    public boolean canCancel() {
        return waiting != null;
    }

    public void cancel() {
        if (waiting != null) waiting.cancel();
    }

    public String message() {
        return message;
    }

    public void listen(Runnable refresh) {
        listener = refresh;
    }

    private void changed() {
        if (!closed && listener != null) listener.run();
    }

    /** Serialize server operations. Only the UI thread may replace the visible account snapshot. */
    @FunctionalInterface
    private interface Request {
        IdentityClient.Account run() throws Exception;
    }

    private void submit(String progress, String done, boolean quiet, Request request) {
        if (busy || closed) return;
        if (quiet) {
            if (checking) return;
            checking = true;
        } else busy = true;
        if (!quiet) {
            message = progress;
            changed();
        }
        var before = active;
        worker.execute(
                () -> {
                    try {
                        complete(request.run(), done, quiet);
                    } catch (VerificationRequired verify) {
                        complete(
                                null,
                                "Verify your email, then sign in to set up Google Authenticator.",
                                false);
                    } catch (CancellationException cancelled) {
                        complete(before, "Cancelled.", false);
                    } catch (IdentityClient.Expired denied) {
                        client.forget();
                        complete(null, "Sign in again with a fresh authenticator code.", quiet);
                    } catch (Exception failure) {
                        if (quiet) {
                            complete(before, "", true);
                            return;
                        }
                        if (before == null) client.forget();
                        complete(
                                before,
                                "Could not confirm the request. Check your connection or try"
                                        + " again.",
                                false);
                    }
                });
    }

    private void complete(IdentityClient.Account next, String notice, boolean quiet) {
        dispatch.accept(
                () -> {
                    if (closed) return;
                    if (quiet) {
                        checking = false;
                        if (busy || Objects.equals(active, next)) return;
                    } else {
                        busy = false;
                        waiting = null;
                    }
                    active = next;
                    message = notice;
                    changed();
                });
    }

    public void start(Action action) {
        if (!available(action)) return;
        if (action == Action.SIGN_OUT) {
            active = null;
            submit(
                    "Signing out…",
                    "Signed out.",
                    false,
                    () -> {
                        client.logout();
                        return null;
                    });
            return;
        }
        String done =
                switch (action) {
                    case PASSWORD -> "Password changed. Sign in again.";
                    case DELETE -> "Account deleted. Your local questbook is unchanged.";
                    default -> "Signed in. The quest editor still uses your local book.";
                };
        submit(
                "Continue in your browser within five minutes.",
                done,
                false,
                () -> {
                    boolean manage = action == Action.PASSWORD || action == Action.DELETE;
                    String proof = manage ? client.intent(action) : null;
                    try (var callback = new BrowserLogin()) {
                        String url = callback.portal(client.api, action, proof);
                        dispatch.accept(
                                () -> {
                                    if (closed) return;
                                    waiting = callback;
                                    changed();
                                    open.accept(url);
                                });
                        String code = callback.await();
                        if (manage) {
                            if (!code.equals(action.name())) throw new IllegalStateException();
                            client.forget();
                            return null;
                        }
                        if ("VERIFY".equals(code)) throw new VerificationRequired();
                        client.exchange(code, callback.verifier);
                        return client.account();
                    }
                });
    }

    private static class VerificationRequired extends Exception {}

    public void update(String name, Profile.Avatar avatar) {
        if (active != null)
            submit("Saving…", "Profile saved.", false, () -> client.edit(name, avatar));
    }

    public void refresh(boolean quiet) {
        if (active != null) submit("Checking sessions…", "", quiet, client::account);
    }

    public void revoke(UUID id) {
        if (active != null)
            submit(
                    "Signing out device…",
                    "Device signed out.",
                    false,
                    () -> {
                        client.revoke(id);
                        return client.account();
                    });
    }

    public void export(Path path) {
        Path save = Path.of(System.getProperty("user.home"), ".irlquestbook", "questbook.json");
        if (path.toAbsolutePath().normalize().equals(save) || Files.isSymbolicLink(path)) {
            message = "Choose an export file separate from your local save.";
            changed();
            return;
        }
        if (active != null)
            submit(
                    "Exporting…",
                    "Account data exported.",
                    false,
                    () -> {
                        var data = client.account();
                        Files.writeString(
                                path, new GsonBuilder().setPrettyPrinting().create().toJson(data));
                        return data;
                    });
    }

    public void close() {
        closed = true;
        listener = null;
        active = null;
        cancel();
        worker.execute(
                () -> {
                    try {
                        client.logout();
                    } catch (Exception ignored) {
                        client.forget();
                    }
                });
        worker.shutdown();
        try {
            worker.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
