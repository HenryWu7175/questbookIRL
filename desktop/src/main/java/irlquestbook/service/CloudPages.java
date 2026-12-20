package irlquestbook.service;

import irlquestbook.model.*;
import irlquestbook.service.BookData.*;
import irlquestbook.shared.CloudPage;
import irlquestbook.shared.CloudPage.*;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Convert only the chosen page. Guest XP, identity and other pages stay on this device. */
public final class CloudPages {
    private final IdentityClient client;
    private final Executor worker;
    private final Consumer<Runnable> dispatch;
    private final CloudAccount session;
    private final Path backups;

    CloudPages(
            CloudAccount session,
            IdentityClient client,
            Executor worker,
            Consumer<Runnable> dispatch,
            Path backups) {
        this.session = session;
        this.client = client;
        this.worker = worker;
        this.dispatch = dispatch;
        this.backups = backups;
    }

    public static CloudPage capture(Page page, Map<UUID, UUID> assignments) {
        return new CloudPage(
                page.getId(),
                page.getName(),
                page.getQuests().stream()
                        .map(BookData::captureQuest)
                        .map(
                                q ->
                                        new Node(
                                                q.id(),
                                                q.name(),
                                                q.description(),
                                                q.x(),
                                                q.y(),
                                                q.manual(),
                                                q.prerequisites(),
                                                q.tasks().stream()
                                                        .map(
                                                                t ->
                                                                        new Task(
                                                                                t.id(),
                                                                                t.name(),
                                                                                t.completed()))
                                                        .toList(),
                                                q.rewards().stream()
                                                        .map(
                                                                r ->
                                                                        new CloudPage.Reward(
                                                                                r.id(),
                                                                                r.name(),
                                                                                r.claimed(),
                                                                                r.xp()))
                                                        .toList(),
                                                assignments.get(q.id())))
                        .toList());
    }

    /** Reuse the local graph loader in a separate book with no autosave or guest references. */
    private static BookData data(CloudPage page) {
        var nodes =
                page.quests().stream()
                        .map(
                                q ->
                                        new NodeData(
                                                q.id(),
                                                q.name(),
                                                q.description(),
                                                q.x(),
                                                q.y(),
                                                q.manual(),
                                                q.prerequisites(),
                                                q.tasks().stream()
                                                        .map(
                                                                t ->
                                                                        new TaskData(
                                                                                t.id(),
                                                                                t.name(),
                                                                                t.completed()))
                                                        .toList(),
                                                q.rewards().stream()
                                                        .map(
                                                                r ->
                                                                        new RewardData(
                                                                                r.id(),
                                                                                r.name(),
                                                                                r.claimed(),
                                                                                r.xp()))
                                                        .toList()))
                        .toList();
        return new BookData(
                BookData.VERSION,
                "Player",
                0L,
                List.of(new PageData(page.id(), page.name(), nodes)),
                "USER");
    }

    public static QuestBook draft(CloudPage page) {
        return data(page).restore();
    }

    /** A failed backup stops the upload before the first network request. */
    static Path backup(CloudPage page, Path folder) throws IOException {
        Path path = folder.resolve(page.id() + "-" + UUID.randomUUID() + ".json");
        new JsonPersistence(path).save(data(page));
        return path;
    }

    public void list(Consumer<List<Summary>> done, Consumer<String> error) {
        execute(client::pages, done, error);
    }

    public void open(UUID id, Consumer<Snapshot> done, Consumer<String> error) {
        execute(() -> client.page(id), done, error);
    }

    public void upload(Page local, Consumer<Snapshot> done, Consumer<String> error) {
        var page = capture(local, Map.of());
        execute(
                () -> {
                    try {
                        backup(page, backups);
                    } catch (IOException failure) {
                        throw new BackupFailure();
                    }
                    return client.write(new Write(0L, page));
                },
                done,
                error);
    }

    public void save(
            CloudPage page, long revision, Consumer<Snapshot> done, Consumer<String> error) {
        execute(() -> client.write(new Write(revision, page)), done, error);
    }

    private static class BackupFailure extends IOException {}

    /** Serialize requests with authentication and discard results when the login changes. */
    private <T> void execute(Callable<T> request, Consumer<T> done, Consumer<String> error) {
        var user = session.currentUser();
        if (user.isEmpty()) {
            error.accept("Sign in again.");
            return;
        }
        worker.execute(
                () -> {
                    try {
                        T result = request.call();
                        dispatch.accept(
                                () -> {
                                    if (session.currentUser().equals(user)) done.accept(result);
                                });
                    } catch (Exception failure) {
                        dispatch.accept(
                                () -> {
                                    if (!session.currentUser().equals(user)) return;
                                    if (failure instanceof IdentityClient.Expired) {
                                        session.refresh(true);
                                        error.accept("Session expired. Sign in again.");
                                    } else if (failure instanceof BackupFailure)
                                        error.accept("Backup failed. The page was not uploaded.");
                                    else if (failure instanceof IdentityClient.PageConflict)
                                        error.accept(
                                                "A different version is already saved. Reopen the"
                                                    + " cloud page to see the latest changes.");
                                    else if (failure instanceof IdentityClient.InvalidPage)
                                        error.accept(
                                                "Check page size, names, quest limits and"
                                                    + " assignments.");
                                    else
                                        error.accept(
                                                "Could not confirm the cloud request. Check your"
                                                    + " connection and retry.");
                                });
                    }
                });
    }
}
