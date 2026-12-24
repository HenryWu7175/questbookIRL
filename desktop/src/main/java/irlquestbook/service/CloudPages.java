package irlquestbook.service;

import irlquestbook.model.*;
import irlquestbook.service.BookData.*;
import irlquestbook.shared.CloudPage;
import irlquestbook.shared.CloudPage.*;
import irlquestbook.shared.Discussion;
import irlquestbook.shared.Sharing.*;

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

    public void linked(String url, Write update, Consumer<Snapshot> done, Consumer<String> error) {
        execute(() -> client.linked(url, update), done, error);
    }

    public void sharing(UUID id, Consumer<Access> done, Consumer<String> error) {
        execute(() -> client.sharing(id), done, error);
    }

    public void generate(
            UUID id, LinkRequest request, Consumer<String> done, Consumer<String> error) {
        execute(() -> client.generate(id, request), done, error);
    }

    public void inbox(Consumer<List<Invitation>> done, Consumer<String> error) {
        execute(client::inbox, done, error);
    }

    public void respond(UUID invite, boolean accept, Runnable done, Consumer<String> error) {
        execute(
                () -> {
                    client.respond(invite, accept);
                    return null;
                },
                ignored -> done.run(),
                error);
    }

    /** Refresh the roster after mutations so subsequent changes use the latest revision. */
    private void manage(
            UUID id,
            String path,
            String method,
            Object input,
            Consumer<Access> done,
            Consumer<String> error) {
        execute(
                () -> {
                    client.manage(id, path, method, input);
                    return client.sharing(id);
                },
                done,
                error);
    }

    public void invite(UUID id, Invite input, Consumer<Access> done, Consumer<String> error) {
        manage(id, "invitations", "POST", input, done, error);
    }

    public void cancel(UUID id, UUID invite, Consumer<Access> done, Consumer<String> error) {
        manage(id, "invitations/" + invite, "DELETE", null, done, error);
    }

    public void revoke(UUID id, Consumer<Access> done, Consumer<String> error) {
        manage(id, "link", "DELETE", null, done, error);
    }

    public void member(
            UUID id, UUID member, Grant grant, Consumer<Access> done, Consumer<String> error) {
        String path = "members/" + member;
        if (grant.role() == null)
            manage(id, path + "?revision=" + grant.expectedRevision(), "DELETE", null, done, error);
        else manage(id, path, "PUT", grant, done, error);
    }

    /** The server chooses the recipient and returns the personalized committed revision. */
    public void progress(
            UUID page,
            Command command,
            String link,
            Consumer<Snapshot> done,
            Consumer<String> error) {
        execute(() -> client.progress(page, command, link), done, error);
    }

    public void comments(
            UUID page,
            UUID quest,
            long before,
            String link,
            Consumer<Discussion.Batch> done,
            Consumer<String> error) {
        execute(() -> client.comments(page, quest, before, link), done, error);
    }

    public void postComment(
            UUID page, Discussion.Post post, String link, Runnable done, Consumer<String> error) {
        execute(
                () -> {
                    client.postComment(page, post, link);
                    return null;
                },
                ignored -> done.run(),
                error);
    }

    public void deleteComment(
            UUID page, UUID comment, String link, Runnable done, Consumer<String> error) {
        execute(
                () -> {
                    client.deleteComment(page, comment, link);
                    return null;
                },
                ignored -> done.run(),
                error);
    }

    public void markRead(
            UUID page, Discussion.Seen seen, String link, Runnable done, Consumer<String> error) {
        execute(
                () -> {
                    client.markRead(page, seen, link);
                    return null;
                },
                ignored -> done.run(),
                error);
    }

    public void changes(
            Snapshot previous, String link, Consumer<Changes> done, Consumer<String> error) {
        execute(() -> client.changes(previous, link), done, error);
    }

    public void operate(
            UUID page,
            Operation operation,
            String link,
            Consumer<Snapshot> done,
            Consumer<String> error) {
        execute(() -> client.operate(page, operation, link), done, error);
    }

    public void list(Consumer<List<Summary>> done, Consumer<String> error) {
        execute(client::pages, done, error);
    }

    /** Keep library preferences independent of edits to the shared graph. */
    public void togglePin(Summary page, Runnable done, Consumer<String> error) {
        execute(
                () -> {
                    client.sidebar(page.id(), new Sidebar(!page.pinned(), page.position()));
                    return null;
                },
                ignored -> done.run(),
                error);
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
                                    else if (failure instanceof IdentityClient.PageUnavailable)
                                        error.accept(
                                                "Page unavailable or access changed. Refresh your"
                                                        + " cloud pages.");
                                    else if (failure instanceof IdentityClient.PageConflict)
                                        error.accept(
                                                "This change conflicts with the saved page or its"
                                                    + " undo history. Refresh and review the latest"
                                                    + " changes.");
                                    else if (failure instanceof IdentityClient.InvalidPage)
                                        error.accept(
                                                "Check page limits and assignments. Reopen"
                                                    + " completed quests before changing tasks or"
                                                    + " rewards.");
                                    else
                                        error.accept(
                                                "Could not confirm the cloud request. Check your"
                                                        + " connection and retry.");
                                });
                    }
                });
    }
}
