package irlquestbook.view;

import irlquestbook.model.*;
import irlquestbook.service.*;
import irlquestbook.shared.CloudPage.Snapshot;
import irlquestbook.shared.CloudPage.Summary;
import irlquestbook.shared.PageAccess.Role;
import irlquestbook.shared.Sharing.Invitation;

import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.util.StringConverter;

import java.util.*;

/** The current account's own pages and pages shared with it. */
final class CloudPagesView extends VBox {
    private final UUID owner;
    private final CloudPages pages;
    private final DesktopSettings settings;
    private final Label status = new Label();
    private final VBox results = new VBox(10);
    private final VBox inbox = new VBox(8);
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
        HBox headingRow =
                new HBox(
                        10,
                        heading,
                        space,
                        action("Open link", this::openLink),
                        action("Refresh", () -> refresh("")));
        headingRow.setAlignment(Pos.CENTER_LEFT);
        status.setWrapText(true);
        getChildren()
                .addAll(
                        explanation,
                        new HBox(10, selection, upload),
                        status,
                        new Separator(),
                        headingRow,
                        inbox,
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
                    inbox.getChildren().clear();
                    if (list.stream().allMatch(page -> page.role() != null))
                        pages.inbox(this::showInvitations, message -> status.setText(message));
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
                                                (summary.role() == null
                                                                ? "Unknown role"
                                                                : summary.role())
                                                        + " · "
                                                        + summary.quests()
                                                        + " quests · Revision "
                                                        + summary.revision()));
                        if (summary.unreadComments() > 0) {
                            var badge =
                                    new Label(
                                            summary.unreadComments() == 1
                                                    ? "1 unread comment"
                                                    : summary.unreadComments()
                                                            + " unread comments");
                            badge.getStyleClass().add("comment-badge");
                            info.getChildren().add(badge);
                        }
                        HBox.setHgrow(info, Priority.ALWAYS);
                        HBox row = new HBox(10, info, action("Open", () -> open(summary.id())));
                        if (summary.role() == Role.OWNER)
                            row.getChildren()
                                    .add(
                                            1,
                                            action(
                                                    "Share",
                                                    () -> {
                                                        new ShareDialog(
                                                                        getScene().getWindow(),
                                                                        summary,
                                                                        pages)
                                                                .showAndWait();
                                                        if (getScene() != null) refresh("");
                                                    }));
                        if (summary.role() != null)
                            row.getChildren()
                                    .add(
                                            1,
                                            action(
                                                    summary.pinned() ? "Unpin" : "Pin",
                                                    () -> {
                                                        setDisable(true);
                                                        pages.togglePin(
                                                                summary,
                                                                () -> refresh(""),
                                                                this::report);
                                                    }));
                        row.setAlignment(Pos.CENTER_LEFT);
                        row.getStyleClass().add("profile-card");
                        results.getChildren().add(row);
                    }
                    report(notice);
                },
                this::report);
    }

    private void showInvitations(List<Invitation> invitations) {
        inbox.getChildren().clear();
        if (!invitations.isEmpty()) inbox.getChildren().add(new Label("Invitations"));
        for (var invite : invitations) {
            Label title =
                    new Label(
                            invite.page()
                                    + " · "
                                    + invite.role()
                                    + "\nFrom "
                                    + invite.sender()
                                    + " · Expires "
                                    + invite.expires().substring(0, 10)
                                    + " UTC");
            title.setMnemonicParsing(false);
            title.setWrapText(true);
            title.setMaxWidth(Double.MAX_VALUE);
            HBox.setHgrow(title, Priority.ALWAYS);
            HBox row =
                    new HBox(
                            8,
                            title,
                            action("Accept", () -> respond(invite, true)),
                            action("Decline", () -> respond(invite, false)));
            row.setAlignment(Pos.CENTER_LEFT);
            row.getStyleClass().add("profile-card");
            inbox.getChildren().add(row);
        }
    }

    private void respond(Invitation invitation, boolean accept) {
        setDisable(true);
        pages.respond(
                invitation.id(),
                accept,
                () -> refresh(accept ? "Page added to your library." : "Invitation declined."),
                this::report);
    }

    private void openLink() {
        TextInputDialog dialog = new TextInputDialog();
        dialog.initOwner(getScene().getWindow());
        dialog.setTitle("Open shared page");
        dialog.setHeaderText("Paste a QuestBook link from this server");
        dialog.showAndWait()
                .map(String::strip)
                .filter(value -> !value.isEmpty())
                .ifPresent(
                        url -> {
                            setDisable(true);
                            pages.linked(
                                    url, null, snapshot -> display(snapshot, url), this::report);
                        });
    }

    private void open(UUID id) {
        setDisable(true);
        status.setText("Opening cloud page…");
        pages.open(id, snapshot -> display(snapshot, null), this::report);
    }

    private void display(Snapshot snapshot, String link) {
        if (getScene() == null) return;
        report("");
        editor =
                new CloudPageEditor(getScene().getWindow(), owner, pages, snapshot, settings, link);
        editor.setOnHidden(
                e -> {
                    editor.dispose();
                    editor = null;
                    if (getScene() != null) refresh("");
                });
        editor.show();
    }
}
