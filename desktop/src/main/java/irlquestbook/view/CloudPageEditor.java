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
    private final boolean editable;
    private final String link;
    private final CloudPages pages;
    private CloudPage.Snapshot saved;
    private final QuestBook book;
    private final Page page;
    private final PageView canvas;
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
        saved = snapshot;
        book = CloudPages.draft(snapshot.page());
        page = book.getPages().getFirst();
        for (var quest : snapshot.page().quests())
            if (quest.assignedTo() != null) assignments.put(quest.id(), quest.assignedTo());
        book.setEditMode(editable);
        canvas = new PageView(page, book, this::details, true);
        canvas.applySettings(settings.enabled());
        initOwner(parent);
        initModality(Modality.WINDOW_MODAL);
        setTitle("QuestBook · Cloud page");
        HBox controls = new HBox(12);
        if (editable) {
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
        controls.setAlignment(Pos.CENTER_LEFT);
        controls.setPadding(new Insets(12));
        controls.getStyleClass().add("profile-card");
        layout.setTop(controls);
        layout.setCenter(canvas);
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
        status.setText(
                "Revision "
                        + saved.revision()
                        + " · "
                        + (editable
                                ? link != null
                                        ? "Shared link · Edit quest structure. Assignments stay"
                                              + " with members."
                                        : "Edit structure and assignments here. Progress and"
                                              + " rewards are preserved."
                                : "Read only. Select a quest to see its details."));
        setOnCloseRequest(
                event -> {
                    if (layout.isDisabled()) {
                        event.consume();
                        return;
                    }
                    if (editable && !saved.page().equals(snapshot())) {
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

    private CloudPage snapshot() {
        return CloudPages.capture(page, assignments);
    }

    private void save() {
        if (!editable) return;
        layout.setDisable(true);
        status.setText("Saving…");
        java.util.function.Consumer<CloudPage.Snapshot> done =
                updated -> {
                    saved = updated;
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

    /** Render the saved data without exposing the local progress and reward controls. */
    private void inspect(UUID id) {
        var node =
                saved.page().quests().stream()
                        .filter(q -> q.id().equals(id))
                        .findFirst()
                        .orElseThrow();
        StringBuilder text = new StringBuilder(Objects.toString(node.description(), ""));
        if (!node.tasks().isEmpty()) text.append("\n\nTasks");
        for (var task : node.tasks())
            text.append(task.completed() ? "\n✓ " : "\n○ ").append(task.name());
        if (!node.rewards().isEmpty()) text.append("\n\nRewards");
        for (var reward : node.rewards()) {
            text.append("\n").append(reward.name());
            if (reward.xp() != null) text.append(" · ").append(reward.xp()).append(" XP");
            if (reward.claimed()) text.append(" (claimed)");
        }
        TextArea body = new TextArea(text.toString().strip());
        body.setEditable(false);
        body.setWrapText(true);
        Dialog<Void> dialog = new Dialog<>();
        dialog.initOwner(this);
        dialog.setTitle("Quest details");
        dialog.setHeaderText(node.name());
        dialog.getDialogPane().setContent(body);
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        dialog.showAndWait();
    }

    private void details(Quest quest) {
        if (!editable) {
            inspect(quest.getId());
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
        canvas.dispose();
    }
}
