package irlquestbook.service;

import irlquestbook.shared.Profile;

import javafx.application.Platform;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** One desktop login at a time. The guest repository is never passed to the provider. */
public final class CloudAccount implements AuthService, AccountService, AutoCloseable {
    private final IdentityClient client;
    private final SessionVault vault;
    private final Consumer<String> browser;
    private final AccountService local;
    private final ScheduledExecutorService worker =
            Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().factory());
    private IdentityClient.Session active;
    private String message = "";
    private Future<?> task, renewal;
    private Runnable listener;
    private BrowserLogin waiting;
    private boolean remembered;
    private int generation;
    private final Consumer<Runnable> dispatch;

    /** Missing or invalid configuration leaves guest startup fully offline. */
    public static CloudAccount configured(AccountService guest, Consumer<String> open) {
        var env = System.getenv();
        try {
            String project = env.getOrDefault("QUESTBOOK_PROJECT_ID", "");
            if (project.isBlank()) return null;
            var client =
                    new IdentityClient(
                            project,
                            env.getOrDefault("QUESTBOOK_API_KEY", ""),
                            env.getOrDefault("QUESTBOOK_GOOGLE_CLIENT_ID", ""),
                            env.getOrDefault("QUESTBOOK_GOOGLE_CLIENT_SECRET", ""),
                            env.getOrDefault("QUESTBOOK_API_URL", "http://127.0.0.1:8080"));
            return new CloudAccount(
                    client, SessionVault.open(project), guest, open, Platform::runLater);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    CloudAccount(
            IdentityClient client,
            SessionVault vault,
            AccountService guest,
            Consumer<String> open,
            Consumer<Runnable> dispatch) {
        this.client = client;
        this.vault = vault;
        local = guest;
        browser = open;
        this.dispatch = dispatch;
    }

    public Optional<UUID> currentUser() {
        return Optional.ofNullable(active).map(IdentityClient.Session::id);
    }

    public Profile profile(Optional<UUID> user) {
        if (user.isEmpty()) return local.profile(user);
        if (!user.equals(currentUser())) throw new IllegalStateException("Account changed");
        return new Profile(active.email(), Profile.Avatar.USER, 0, 0, 0, 0);
    }

    public boolean busy() {
        return task != null;
    }

    public String message() {
        return message;
    }

    public void listen(Runnable change) {
        listener = change;
    }

    private void notifyView() {
        if (listener != null) listener.run();
    }

    public boolean available(Action action) {
        if (busy()) return false;
        if (active != null || action == Action.SIGN_OUT)
            return active != null && action == Action.SIGN_OUT;
        return switch (action) {
            case GOOGLE -> !client.client.isBlank();
            case RESTORE -> vault != null;
            default -> true;
        };
    }

    public void start(Action action) {
        start(action, false);
    }

    public void start(Action action, boolean remember) {
        if (!available(action)) return;
        if (action == Action.SIGN_OUT) {
            if (renewal != null) renewal.cancel(false);
            active = null;
        }
        run(action, remember && vault != null, null);
    }

    /** All network and credential operations are serialized off the JavaFX thread. */
    private void run(Action action, boolean remember, IdentityClient.Session previous) {
        int request = ++generation;
        message =
                previous != null
                        ? "Refreshing sign-in…"
                        : switch (action) {
                            case SIGN_OUT -> "Signing out…";
                            case RESTORE -> "Checking saved session…";
                            default -> "Finish in your browser within five minutes.";
                        };
        task =
                worker.submit(
                        () -> {
                            try {
                                if (action == Action.SIGN_OUT) {
                                    if (vault != null) vault.clear();
                                    finish(request, null, false, "Signed out on this device.");
                                    return;
                                }
                                String token =
                                        previous != null
                                                ? previous.refresh()
                                                : action == Action.RESTORE
                                                        ? vault.read()
                                                        : login(action);
                                if (token.equals("RESET") || token.equals("VERIFY")) {
                                    finish(
                                            request,
                                            null,
                                            false,
                                            token.equals("RESET")
                                                    ? "Check your inbox for a reset link if the"
                                                          + " account exists."
                                                    : "Verify your email, then sign in again.");
                                    return;
                                }
                                if (token.isBlank()) throw new IllegalArgumentException();
                                var session = client.refresh(token);
                                if (!session.expires().isAfter(Instant.now())
                                        || previous != null && !session.id().equals(previous.id()))
                                    throw new IllegalStateException();
                                boolean persist =
                                        remember || previous == null && action == Action.RESTORE;
                                if (Thread.interrupted()) return;
                                if (vault != null) {
                                    if (persist) vault.save(session.refresh());
                                    else if (previous == null) vault.clear();
                                }
                                finish(
                                        request,
                                        session,
                                        persist,
                                        "Signed in. The quest editor still uses your local book.");
                            } catch (CancellationException cancelled) {
                                finish(request, null, false, "Cancelled.");
                            } catch (Exception failure) {
                                finish(
                                        request,
                                        null,
                                        false,
                                        previous != null
                                                ? "Session expired. Sign in again."
                                                : switch (action) {
                                                    case SIGN_OUT ->
                                                            "Signed out of the app. Could not"
                                                                + " remove the saved credential"
                                                                + " from this device.";
                                                    case RESTORE ->
                                                            "No usable saved session. Please sign"
                                                                + " in.";
                                                    default ->
                                                            "Could not finish. Check your"
                                                                + " connection and account"
                                                                + " settings, then try again.";
                                                });
                            }
                        });
        notifyView();
    }

    private String login(Action action) throws Exception {
        try (var callback = new BrowserLogin(action, client.key)) {
            String url =
                    action == Action.GOOGLE
                            ? callback.googleUrl(client.client)
                            : callback.origin + "/" + callback.state;
            dispatch.accept(
                    () -> {
                        waiting = callback;
                        notifyView();
                        browser.accept(url);
                    });
            String result = callback.await();
            dispatch.accept(
                    () -> {
                        waiting = null;
                        message = "Checking account…";
                        notifyView();
                    });
            if (action == Action.GOOGLE && !result.isBlank())
                return client.google(callback, result);
            return result;
        }
    }

    /** Drop callbacks from cancelled flows and renew shortly before provider expiry. */
    private void finish(
            int request, IdentityClient.Session session, boolean persist, String notice) {
        dispatch.accept(
                () -> {
                    if (request != generation) return;
                    waiting = null;
                    active = session;
                    remembered = persist;
                    message = notice;
                    task = null;
                    if (session != null) {
                        long delay =
                                Math.max(
                                        1,
                                        Duration.between(Instant.now(), session.expires())
                                                        .toSeconds()
                                                - 60);
                        renewal =
                                worker.schedule(
                                        () ->
                                                dispatch.accept(
                                                        () -> {
                                                            if (request == generation
                                                                    && active == session)
                                                                run(
                                                                        Action.RESTORE,
                                                                        remembered,
                                                                        session);
                                                        }),
                                        delay,
                                        TimeUnit.SECONDS);
                    }
                    notifyView();
                });
    }

    public boolean canCancel() {
        return waiting != null;
    }

    public void cancel() {
        if (waiting != null) waiting.cancel();
    }

    public void close() {
        generation++;
        cancel();
        worker.shutdownNow();
        active = null;
        listener = null;
    }
}
