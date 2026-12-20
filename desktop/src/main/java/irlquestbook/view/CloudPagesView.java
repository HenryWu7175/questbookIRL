package irlquestbook.view;

import irlquestbook.model.*;
import irlquestbook.service.*;
import irlquestbook.shared.CloudPage.Summary;

import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.util.StringConverter;

import java.util.*;

/** Explicit transfers between the local book and the current account's private library. */
final class CloudPagesView extends VBox {
    private final UUID owner;
    private final CloudPages pages;
    private final DesktopSettings settings;
    private final Label status = new Label();
    private final VBox results = new VBox(10);
    private final ComboBox<Page> selection = new ComboBox<>();
    private CloudPageEditor editor;

    CloudPagesView(QuestBook local, CloudAccount account, DesktopSettings settings) {
        super(14);
        this.settings = settings;
        owner = account.currentUser().orElseThrow();
        pages = account.pages();
        selection.getItems().setAll(local.getPages());
        selection.setConverter(
                new StringConverter<>() {
                    public String toString(Page page) {
                        return page == null ? "" : page.getName();
                    }

                    public Page fromString(String value) {
                        throw new UnsupportedOperationException();
                    }
                });
        selection.setPromptText("Choose a local page");
        selection.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(selection, Priority.ALWAYS);
        Button upload = action("Upload page", this::upload);
        upload.disableProperty().bind(selection.valueProperty().isNull());
        Label explanation =
                new Label(
                        "Upload a private copy with its quests, tasks and progress. A backup is"
                                + " saved on this device first. Local changes stay separate.");
        explanation.setWrapText(true);
        Label heading = new Label("My cloud pages");
        heading.getStyleClass().add("profile-value");
        Region space = new Region();
        HBox.setHgrow(space, Priority.ALWAYS);
        HBox headingRow = new HBox(10, heading, space, action("Refresh", () -> refresh("")));
        headingRow.setAlignment(Pos.CENTER_LEFT);
        status.setWrapText(true);
        getChildren()
                .addAll(
                        explanation,
                        new HBox(10, selection, upload),
                        status,
                        new Separator(),
                        headingRow,
                        results);
        sceneProperty()
                .addListener(
                        (obs, before, after) -> {
                            if (after == null && editor != null) editor.hide();
                            if (after != null) refresh("");
                        });
    }

    boolean belongsTo(Optional<UUID> current) {
        return current.filter(owner::equals).isPresent();
    }

    private static Button action(String title, Runnable action) {
        Button button = new Button(title);
        button.getStyleClass().addAll("profile-action", "clickable");
        button.setOnAction(e -> action.run());
        return button;
    }

    private void report(String text) {
        setDisable(false);
        status.setText(text);
    }

    private void upload() {
        Page local = selection.getValue();
        if (local == null) return;
        setDisable(true);
        status.setText("Backing up and uploading…");
        pages.upload(
                local,
                saved -> refresh("Uploaded. Backup saved in ~/.irlquestbook/upload-backups."),
                this::report);
    }

    private void refresh(String notice) {
        setDisable(true);
        status.setText("Loading cloud pages…");
        pages.list(
                list -> {
                    results.getChildren().clear();
                    if (list.isEmpty()) results.getChildren().add(new Label("No cloud pages yet."));
                    for (Summary summary : list) {
                        Label name = new Label(summary.name());
                        name.setMnemonicParsing(false);
                        name.setWrapText(true);
                        name.getStyleClass().add("profile-label");
                        VBox info =
                                new VBox(
                                        4,
                                        name,
                                        new Label(
                                                summary.quests()
                                                        + " quests · Revision "
                                                        + summary.revision()));
                        HBox.setHgrow(info, Priority.ALWAYS);
                        HBox row = new HBox(10, info, action("Open", () -> open(summary.id())));
                        row.setAlignment(Pos.CENTER_LEFT);
                        row.getStyleClass().add("profile-card");
                        results.getChildren().add(row);
                    }
                    report(notice);
                },
                this::report);
    }

    private void open(UUID id) {
        setDisable(true);
        status.setText("Opening cloud page…");
        pages.open(
                id,
                snapshot -> {
                    if (getScene() == null) return;
                    report("");
                    editor =
                            new CloudPageEditor(
                                    getScene().getWindow(), owner, pages, snapshot, settings);
                    editor.setOnHidden(
                            e -> {
                                editor.dispose();
                                editor = null;
                                if (getScene() != null) refresh("");
                            });
                    editor.show();
                },
                this::report);
    }
}
