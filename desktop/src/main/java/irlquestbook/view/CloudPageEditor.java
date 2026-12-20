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

/** A private draft has its own graph, camera and tools. Only Save writes the expected revision. */
final class CloudPageEditor extends Stage {
    private final UUID owner;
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
            UUID owner,
            CloudPages pages,
            CloudPage.Snapshot snapshot,
            DesktopSettings settings) {
        this.owner = owner;
        this.pages = pages;
        saved = snapshot;
        book = CloudPages.draft(snapshot.page());
        page = book.getPages().getFirst();
        for (var quest : snapshot.page().quests())
            if (quest.assignedTo() != null) assignments.put(quest.id(), quest.assignedTo());
        book.setEditMode(true);
        canvas = new PageView(page, book, this::details, true);
        canvas.applySettings(settings.enabled());
        initOwner(parent);
        initModality(Modality.WINDOW_MODAL);
        setTitle("QuestBook · Private cloud page");
        TextField name = new TextField(page.getName());
        name.setAccessibleText("Page name");
        EditorLimits.name(name);
        name.textProperty().bindBidirectional(page.nameProperty());
        HBox.setHgrow(name, Priority.ALWAYS);
        Button save = new Button("Save changes");
        save.getStyleClass().addAll("profile-action", "profile-primary", "clickable");
        save.setOnAction(event -> save());
        HBox controls = new HBox(12, name, new ToolbarView(book, null), save);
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
                        + " · Edit structure and assignments here. Progress and rewards are"
                        + " preserved.");
        setOnCloseRequest(
                event -> {
                    if (layout.isDisabled()) {
                        event.consume();
                        return;
                    }
                    if (!saved.page().equals(snapshot())) {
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
        layout.setDisable(true);
        status.setText("Saving…");
        pages.save(
                snapshot(),
                saved.revision(),
                updated -> {
                    saved = updated;
                    layout.setDisable(false);
                    status.setText("Saved revision " + saved.revision() + ".");
                },
                error -> {
                    layout.setDisable(false);
                    status.setText(error);
                });
    }

    /** Assignment targets stay restricted to the owner until memberships exist. */
    private void details(Quest quest) {
        layout.setDisable(true);
        CheckBox assigned = new CheckBox("Assigned to me");
        assigned.setSelected(assignments.containsKey(quest.getId()));
        assigned.setOnAction(
                event -> {
                    if (assigned.isSelected()) assignments.put(quest.getId(), owner);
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
        panel.setTop(assigned);
        BorderPane.setAlignment(assigned, Pos.CENTER);
        BorderPane.setMargin(assigned, new Insets(10, 0, 0, 0));
        root.getChildren().addAll(shade, panel);
    }

    void dispose() {
        canvas.dispose();
    }
}
