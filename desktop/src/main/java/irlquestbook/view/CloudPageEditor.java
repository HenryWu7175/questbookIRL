package irlquestbook.view;

import irlquestbook.model.*;
import irlquestbook.service.CloudPages;
import irlquestbook.service.DesktopSettings;
import irlquestbook.shared.CloudPage;
import irlquestbook.shared.CloudPage.Operation;
import irlquestbook.shared.PageDelta;

import javafx.geometry.*;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.input.*;
import javafx.scene.layout.*;
import javafx.stage.*;

import org.kordamp.ikonli.feather.Feather;

import java.util.*;

/** Each cloud page has an isolated camera and draft. Only editors and owners can save. */
final class CloudPageEditor extends Stage {
    private final UUID actor;
    private boolean editable;
    private boolean editing;
    private final DesktopSettings settings;
    private boolean polling, disposed;

    // Only server operation IDs belong here. Local QuestBook snapshots never cross users.
    private record Entry(UUID id, long revision, UUID quest) {}

    private final Deque<Entry> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    private final Button reload = new Button("Discard draft and reload");
    private CloudPage.Snapshot conflicting;

    private final javafx.animation.Timeline timer =
            new javafx.animation.Timeline(
                    new javafx.animation.KeyFrame(javafx.util.Duration.seconds(6), e -> poll()));
    private final String link;
    private final CloudPages pages;
    private CloudPage.Snapshot saved;
    private QuestBook book;
    private Page page;
    private PageView canvas;
    private final StackPane root = new StackPane();
    private final BorderPane layout = new BorderPane();
    private final Map<UUID, UUID> assignments = new HashMap<>();
    private final Label status = new Label();
    private final Button comments = new Button("Comments");

    CloudPageEditor(
            Window parent,
            UUID actor,
            CloudPages pages,
            CloudPage.Snapshot snapshot,
            DesktopSettings settings) {
        this(parent, actor, pages, snapshot, settings, null);
    }

    CloudPageEditor(
            Window parent,
            UUID actor,
            CloudPages pages,
            CloudPage.Snapshot snapshot,
            DesktopSettings settings,
            String link) {
        this.link = link;
        this.actor = actor;
        editable = snapshot.role() != null && snapshot.role().canEdit();
        this.pages = pages;
        this.settings = settings;
        initOwner(parent);
        initModality(Modality.WINDOW_MODAL);
        setTitle("QuestBook · Cloud page");
        install(snapshot, editable && snapshot.progress() == null);
        timer.setCycleCount(javafx.animation.Animation.INDEFINITE);
        setOnShown(e -> timer.play());
        status.setWrapText(true);
        status.setPadding(new Insets(8, 14, 8, 14));
        reload.setVisible(false);
        reload.managedProperty().bind(reload.visibleProperty());
        reload.setOnAction(e -> discard());
        comments.managedProperty().bind(comments.visibleProperty());
        comments.setOnAction(
                e -> {
                    layout.setDisable(true);
                    new CommentDialog(this, pages, saved, null, link).showAndWait();
                    layout.setDisable(false);
                    poll();
                });
        HBox bottom = new HBox(8, status, reload, comments);
        bottom.setPadding(new Insets(4, 12, 4, 0));
        HBox.setHgrow(status, Priority.ALWAYS);
        bottom.setAlignment(Pos.CENTER_LEFT);
        layout.setBottom(bottom);
        layout.getStyleClass().add("page");
        root.getChildren().add(layout);
        var scene = new Scene(root, 960, 650);
        scene.getStylesheets().add(getClass().getResource("/style.css").toExternalForm());
        setScene(scene);
        scene.addEventFilter(
                KeyEvent.KEY_PRESSED,
                e -> {
                    if (!editing
                            || !saved.collaboration()
                            || layout.isDisabled()
                            || !e.isShortcutDown()
                            || scene.getFocusOwner() instanceof TextInputControl) return;
                    if (e.getCode() == KeyCode.Z
                            || (e.getCode() == KeyCode.Y && e.isControlDown())) {
                        replay(e.getCode() == KeyCode.Y || e.isShiftDown());
                        e.consume();
                    }
                });
        setMinWidth(900);
        setMinHeight(480);
        setOnCloseRequest(
                event -> {
                    if (layout.isDisabled()) {
                        event.consume();
                        return;
                    }
                    if (dirty()) {
                        Alert discard =
                                new Alert(
                                        Alert.AlertType.CONFIRMATION,
                                        "Discard unsaved cloud changes?",
                                        ButtonType.CANCEL,
                                        ButtonType.OK);
                        discard.initOwner(this);
                        if (discard.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK)
                            event.consume();
                    }
                });
    }

    /** Replace a clean draft only. Preserve camera position across page revisions. */
    private void install(CloudPage.Snapshot snapshot, boolean edit) {
        install(snapshot, edit, snapshot.page());
    }

    /** Keep the server baseline separate from a draft rebased onto a newer revision. */
    private void install(CloudPage.Snapshot snapshot, boolean edit, CloudPage draft) {
        conflicting = null;
        reload.setVisible(false);
        if (snapshot.progress() != null) {
            // A remote claim also invalidates earlier completion entries, but never map moves.
            var locked = new HashSet<UUID>();
            for (var node : snapshot.page().quests())
                if (node.rewards().stream().anyMatch(CloudPage.Reward::claimed))
                    locked.add(node.id());
            undo.removeIf(entry -> locked.contains(entry.quest()));
            redo.removeIf(entry -> locked.contains(entry.quest()));
        }
        undo.removeIf(entry -> entry.revision() <= snapshot.revision() - 100);
        redo.removeIf(entry -> entry.revision() <= snapshot.revision() - 100);
        PageView previous = canvas;
        editable = snapshot.role() != null && snapshot.role().canEdit();
        editing = edit && editable;
        saved = snapshot;
        updateComments(snapshot);
        book = CloudPages.draft(draft);
        page = book.getPages().getFirst();
        assignments.clear();
        for (var quest : page.getQuests())
            quest.setRewardRecipient(
                    editable
                            && saved.progress() != null
                            && saved.progress().mine().contains(quest.getId()));
        for (var quest : draft.quests())
            if (quest.assignedTo() != null) assignments.put(quest.id(), quest.assignedTo());
        book.setEditMode(editing);
        canvas = new PageView(page, book, this::details, true);
        canvas.applySettings(settings.enabled());
        if (previous != null) {
            canvas.copyCamera(previous);
            previous.dispose();
        }
        HBox controls = new HBox(12);
        if (editing) {
            TextField name = new TextField(page.getName());
            name.setAccessibleText("Page name");
            EditorLimits.name(name);
            name.textProperty().bindBidirectional(page.nameProperty());
            HBox.setHgrow(name, Priority.ALWAYS);
            Button save = new Button("Save changes");
            save.getStyleClass().addAll("profile-action", "profile-primary", "clickable");
            save.setOnAction(event -> save());
            name.setPrefColumnCount(8);
            name.setMinWidth(64);
            var tools = new ToolbarView(book, null);
            if (saved.collaboration()) {
                var back =
                        ToolbarView.historyButton(
                                "Undo saved change",
                                "Ctrl/Cmd+Z",
                                Feather.CORNER_UP_LEFT,
                                () -> replay(false));
                var forward =
                        ToolbarView.historyButton(
                                "Redo saved change",
                                "Ctrl/Cmd+Shift+Z",
                                Feather.CORNER_UP_RIGHT,
                                () -> replay(true));
                back.setDisable(undo.isEmpty());
                forward.setDisable(redo.isEmpty());
                tools.getChildren().addAll(back, forward);
            }
            controls.getChildren().addAll(name, tools, save);
        } else {
            Label title = new Label(page.getName());
            title.getStyleClass().add("profile-label");
            controls.getChildren().add(title);
        }
        if (editable && saved.progress() != null) {
            Button toggle = new Button(editing ? "Progress" : "Edit map");
            toggle.setOnAction(
                    e -> {
                        if (dirty()) {
                            status.setText("Save map edits before switching to progress.");
                            return;
                        }
                        install(saved, !editing);
                    });
            controls.getChildren().add(toggle);
        }
        if (saved.progress() != null && link == null) {
            Button history = new Button("Activity");
            history.setOnAction(e -> activity());
            controls.getChildren().add(history);
        }
        controls.setAlignment(Pos.CENTER_LEFT);
        controls.setPadding(new Insets(12));
        controls.getStyleClass().add("profile-card");
        layout.setTop(controls);
        layout.setCenter(canvas);

        status.setText(
                "Revision "
                        + saved.revision()
                        + (saved.progress() == null
                                ? ""
                                : " · " + saved.progress().xp() + " cloud XP")
                        + (editing
                                ? " · Edit map and assignments, then save."
                                : editable
                                        ? " · Select a quest to update progress. Changes save"
                                                + " immediately."
                                        : " · Read only."));
    }

    /** A missing count means the server predates discussions. Guests never open this editor. */
    private void updateComments(CloudPage.Snapshot snapshot) {
        Integer count = snapshot.progress() == null ? null : snapshot.progress().unreadComments();
        comments.setVisible(count != null);
        comments.setText(count == null || count == 0 ? "Comments" : "Comments (" + count + ")");
        comments.getStyleClass().remove("comment-badge");
        if (count != null && count > 0) comments.getStyleClass().add("comment-badge");
    }

    private boolean dirty() {
        return editing && !saved.page().equals(snapshot());
    }

    /** Discard late replies and never overwrite an editor's pending changes. */
    private void poll() {
        if (polling || disposed || layout.isDisabled() || !isShowing()) return;
        polling = true;
        var initial = saved;
        java.util.function.Consumer<CloudPage.Changes> done =
                feed -> {
                    var next = feed.snapshot();
                    polling = false;
                    if (disposed || saved != initial || layout.isDisabled()) return;
                    if (next == saved) return;
                    updateComments(next);
                    // New unread counts alone must not rebuild the canvas or interrupt a drag.
                    if (next.role() == saved.role()
                            && next.revision() == saved.revision()
                            && next.progress() != null
                            && saved.progress() != null
                            && next.progress().xp() == saved.progress().xp()) {
                        saved = next;
                        return;
                    }
                    if (dirty() && next.role().canEdit()) {
                        try {
                            var merged =
                                    PageDelta.between(saved.page(), snapshot()).apply(next.page());
                            install(next, true, merged);
                            status.setText(
                                    "Updated to revision "
                                            + next.revision()
                                            + ". Review your merged draft before saving.");
                        } catch (PageDelta.Conflict conflict) {
                            conflicting = next;
                            reload.setVisible(true);
                            status.setText(
                                    "Conflicting edits at revision "
                                            + next.revision()
                                            + ". Your draft is intact. Revert the overlapping edit"
                                            + " or reload.");
                        }
                        return;
                    }
                    install(next, editing);
                    if (feed.reset())
                        status.setText(
                                "Refreshed from the full page at revision "
                                        + next.revision()
                                        + ".");
                    else if (!feed.changes().isEmpty())
                        status.setText(
                                "Revision "
                                        + next.revision()
                                        + " - "
                                        + feed.changes().size()
                                        + " new changes - "
                                        + next.progress().xp()
                                        + " cloud XP");
                };
        java.util.function.Consumer<String> failed =
                message -> {
                    polling = false;
                    if (disposed || saved != initial) return;
                    status.setText(message);
                    if (message.startsWith("Page unavailable")
                            || message.startsWith("Session expired")) hide();
                };
        pages.changes(initial, link, done, failed);
    }

    private CloudPage snapshot() {
        return CloudPages.capture(page, assignments);
    }

    private void discard() {
        if (conflicting == null) return;
        var dialog =
                new Alert(
                        Alert.AlertType.CONFIRMATION,
                        "Discard all unsaved edits and load the latest revision?",
                        ButtonType.CANCEL,
                        ButtonType.OK);
        dialog.initOwner(this);
        layout.setDisable(true);
        boolean confirmed = dialog.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK;
        layout.setDisable(false);
        if (confirmed && conflicting != null) install(conflicting, true);
    }

    /**
     * Undo and redo always target this window's last successful operation of the requested kind.
     */
    private void replay(boolean forward) {
        if (!editable || !editing || layout.isDisabled()) return;
        var source = forward ? redo : undo;
        if (source.isEmpty()) return;
        if (dirty()) {
            status.setText("Save your draft before undoing a shared change.");
            return;
        }
        submit(
                new Operation(UUID.randomUUID(), saved.revision(), null, null, source.peek().id()),
                forward);
    }

    private void submit(Operation op, boolean forward) {
        layout.setDisable(true);
        status.setText("Saving changes...");
        pages.operate(
                saved.page().id(),
                op,
                link,
                updated -> {
                    if (disposed) return;
                    layout.setDisable(false);
                    var entry =
                            new Entry(
                                    op.id(),
                                    op.expectedRevision() + 1,
                                    op.progress() == null ? null : op.progress().questId());
                    if (op.inverseOf() != null) {
                        var previous = (forward ? redo : undo).pop();
                        (forward ? undo : redo)
                                .push(new Entry(entry.id(), entry.revision(), previous.quest()));
                    } else {
                        redo.clear();
                        if (op.progress() == null
                                || (op.progress().action() != CloudPage.Action.CLAIM
                                        && op.progress().action() != CloudPage.Action.CLAIM_ALL))
                            undo.push(entry);
                        else undo.removeIf(e -> entry.quest().equals(e.quest()));
                    }
                    install(updated, editing);
                    status.setText("Saved revision " + updated.revision() + ".");
                },
                message -> {
                    if (disposed) return;
                    layout.setDisable(false);
                    status.setText(message);
                    poll();
                });
    }

    private void save() {
        if (!editable || !dirty()) return;
        if (conflicting != null) {
            poll();
            return;
        }
        if (saved.collaboration()) {
            submit(
                    new Operation(UUID.randomUUID(), saved.revision(), snapshot(), null, null),
                    false);
            return;
        }
        layout.setDisable(true);
        status.setText("Saving…");
        java.util.function.Consumer<CloudPage.Snapshot> done =
                updated -> {
                    install(updated, true);
                    layout.setDisable(false);
                    status.setText("Saved revision " + saved.revision() + ".");
                };
        java.util.function.Consumer<String> failed =
                error -> {
                    layout.setDisable(false);
                    status.setText(error);
                };
        if (link == null) pages.save(snapshot(), saved.revision(), done, failed);
        else pages.linked(link, new CloudPage.Write(saved.revision(), snapshot()), done, failed);
    }

    private void activity() {
        var names = new HashMap<UUID, String>();
        for (var node : saved.page().quests()) names.put(node.id(), node.name());
        var lines = new StringBuilder();
        for (var event : saved.progress().recent()) {
            lines.append("Rev ")
                    .append(event.revision())
                    .append(" · ")
                    .append(event.actor())
                    .append(" · ")
                    .append(event.action().toLowerCase(Locale.ROOT))
                    .append(" · ")
                    .append(names.getOrDefault(event.questId(), "Removed quest"));
            if (event.xp() > 0) lines.append(" · +").append(event.xp()).append(" XP");
            lines.append("\n");
        }
        TextArea text = new TextArea(lines.isEmpty() ? "No activity yet." : lines.toString());
        text.setEditable(false);
        text.setWrapText(true);
        Dialog<Void> dialog = new Dialog<>();
        dialog.initOwner(this);
        dialog.setTitle("Recent page activity");
        dialog.getDialogPane().setContent(text);
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        dialog.showAndWait();
    }

    private void inspect(Quest quest) {
        var node =
                saved.page().quests().stream()
                        .filter(q -> q.id().equals(quest.getId()))
                        .findFirst()
                        .orElseThrow();
        layout.setDisable(true);
        var dialog = new CloudProgressDialog(this, saved, node, quest, editable);
        if (comments.isVisible())
            dialog.addComments(
                    parent -> new CommentDialog(parent, pages, saved, node, link).showAndWait());
        var command = dialog.showAndWait();
        if (command.isEmpty()) {
            layout.setDisable(false);
            poll();
            return;
        }
        status.setText("Saving progress…");
        if (saved.collaboration()) {
            submit(
                    new Operation(UUID.randomUUID(), saved.revision(), null, command.get(), null),
                    false);
            return;
        }
        pages.progress(
                saved.page().id(),
                command.get(),
                link,
                updated -> {
                    if (disposed) return;
                    layout.setDisable(false);
                    install(updated, false);
                },
                message -> {
                    layout.setDisable(false);
                    status.setText(message);
                    poll();
                });
    }

    private void details(Quest quest) {
        if (!editing) {
            inspect(quest);
            return;
        }
        if (!editable) {
            return;
        }
        layout.setDisable(true);
        CheckBox assigned = new CheckBox("Assigned to me");
        assigned.setSelected(actor.equals(assignments.get(quest.getId())));
        assigned.setOnAction(
                event -> {
                    if (assigned.isSelected()) assignments.put(quest.getId(), actor);
                    else assignments.remove(quest.getId());
                });
        assigned.getStyleClass().add("profile-action");
        Region shade = new Region();
        shade.setStyle("-fx-background-color: rgba(0,0,0,0.4);");
        StackPane overlay = new StackPane();
        QuestDetailView detail =
                new QuestDetailView(
                        overlay,
                        page,
                        quest,
                        book,
                        () -> {
                            root.getChildren().setAll(layout);
                            layout.setDisable(false);
                        });
        overlay.getChildren().add(detail);
        BorderPane panel = new BorderPane(overlay);
        if (link == null) panel.setTop(assigned);
        BorderPane.setAlignment(assigned, Pos.CENTER);
        BorderPane.setMargin(assigned, new Insets(10, 0, 0, 0));
        root.getChildren().addAll(shade, panel);
    }

    void dispose() {
        disposed = true;
        timer.stop();
        canvas.dispose();
    }
}
