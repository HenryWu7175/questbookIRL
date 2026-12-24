package irlquestbook.view;

import irlquestbook.model.*;
import irlquestbook.service.CloudPages;
import irlquestbook.service.DesktopSettings;
import irlquestbook.shared.CloudPage;

import javafx.geometry.*;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.*;

import java.util.*;

/** Each cloud page has an isolated camera and draft. Only editors and owners can save. */
final class CloudPageEditor extends Stage {
    private final UUID actor;
    private boolean editable;
    private boolean editing;
    private final DesktopSettings settings;
    private boolean polling, disposed;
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
        layout.setBottom(status);
        layout.getStyleClass().add("page");
        root.getChildren().add(layout);
        var scene = new Scene(root, 960, 650);
        scene.getStylesheets().add(getClass().getResource("/style.css").toExternalForm());
        setScene(scene);
        setMinWidth(740);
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
        PageView previous = canvas;
        editable = snapshot.role() != null && snapshot.role().canEdit();
        editing = edit && editable;
        saved = snapshot;
        book = CloudPages.draft(snapshot.page());
        page = book.getPages().getFirst();
        assignments.clear();
        for (var quest : page.getQuests())
            quest.setRewardRecipient(
                    editable
                            && saved.progress() != null
                            && saved.progress().mine().contains(quest.getId()));
        for (var quest : snapshot.page().quests())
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
            controls.getChildren().addAll(name, new ToolbarView(book, null), save);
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

    private boolean dirty() {
        return editing && !saved.page().equals(snapshot());
    }

    /** Discard late replies and never overwrite an editor's pending changes. */
    private void poll() {
        if (polling || disposed || layout.isDisabled() || !isShowing()) return;
        polling = true;
        var initial = saved;
        java.util.function.Consumer<CloudPage.Snapshot> done =
                next -> {
                    polling = false;
                    if (disposed || saved != initial || layout.isDisabled()) return;
                    if (next.role() == saved.role()
                            && next.revision() == saved.revision()
                            && Objects.equals(next.progress(), saved.progress())) return;
                    if (dirty() && next.role() == saved.role()) {
                        status.setText(
                                "A newer version is available. Your draft is unchanged. Reopen to"
                                        + " reload.");
                        return;
                    }
                    install(next, editing);
                };
        java.util.function.Consumer<String> failed =
                message -> {
                    polling = false;
                    if (disposed || saved != initial) return;
                    status.setText(message);
                    if (message.startsWith("Page unavailable")
                            || message.startsWith("Session expired")) hide();
                };
        pages.poll(initial, link, done, failed);
    }

    private CloudPage snapshot() {
        return CloudPages.capture(page, assignments);
    }

    private void save() {
        if (!editable) return;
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
        var command = dialog.showAndWait();
        if (command.isEmpty()) {
            layout.setDisable(false);
            return;
        }
        status.setText("Saving progress…");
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
