package irlquestbook.view;

import irlquestbook.model.Page;
import irlquestbook.service.CloudPages;
import irlquestbook.service.SharingService;
import irlquestbook.shared.CloudPage.*;
import irlquestbook.shared.PageAccess;
import irlquestbook.shared.PageAccess.Role;
import irlquestbook.shared.Sharing.*;

import javafx.geometry.*;
import javafx.scene.control.*;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.*;
import javafx.stage.Window;

import org.kordamp.ikonli.feather.Feather;
import org.kordamp.ikonli.javafx.FontIcon;

import java.util.Locale;

/** Local pages stay offline. Only a cloud owner can load a live roster and issue links. */
final class ShareDialog extends Dialog<Void> {
    /** Resolve the cloud copy without silently uploading or overwriting local work. */
    static void openCloud(Window owner, Page page, CloudPages pages) {
        java.util.function.Consumer<String> error =
                message -> {
                    Alert alert = new Alert(Alert.AlertType.INFORMATION, message, ButtonType.OK);
                    alert.initOwner(owner);
                    alert.setHeaderText("Share page");
                    alert.show();
                };
        pages.list(
                list -> {
                    var existing =
                            list.stream().filter(p -> p.id().equals(page.getId())).findFirst();
                    if (existing.isPresent()) {
                        if (existing.get().role() != Role.OWNER)
                            error.accept("Only the cloud page owner can manage access.");
                        else new ShareDialog(owner, existing.get(), pages).show();
                        return;
                    }
                    Alert confirm =
                            new Alert(
                                    Alert.AlertType.CONFIRMATION,
                                    "Upload a private copy with tasks, rewards and progress before"
                                            + " sharing? Local changes stay separate.",
                                    ButtonType.CANCEL,
                                    ButtonType.OK);
                    confirm.initOwner(owner);
                    confirm.setHeaderText("Upload “" + page.getName() + "” to Cloud pages?");
                    if (confirm.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) return;
                    pages.upload(
                            page,
                            saved -> {
                                if (saved.role() != Role.OWNER) {
                                    error.accept("Sharing is unavailable on this server.");
                                    return;
                                }
                                var doc = saved.page();
                                var summary =
                                        new Summary(
                                                doc.id(),
                                                doc.name(),
                                                saved.revision(),
                                                doc.quests().size(),
                                                saved.role(),
                                                false,
                                                0,
                                                0);
                                new ShareDialog(owner, summary, pages).show();
                            },
                            error);
                },
                error);
    }

    private final Label notice = new Label();
    private final VBox content = new VBox(10);
    private Summary cloud;
    private CloudPages pages;
    private String issued;

    ShareDialog(Window owner, Summary cloud, CloudPages pages) {
        initOwner(owner);
        this.cloud = cloud;
        this.pages = pages;
        setTitle("Share cloud copy");
        DialogPane pane = getDialogPane();
        pane.getStylesheets().add(ShareDialog.class.getResource("/style.css").toExternalForm());
        pane.getStyleClass().add("share-dialog");
        pane.setPrefWidth(540);
        pane.getButtonTypes().add(ButtonType.CLOSE);
        Label title = new Label("Share “" + cloud.name() + "”", new FontIcon(Feather.SHARE_2));
        title.setMnemonicParsing(false);
        title.getStyleClass().add("share-heading");
        title.setMaxWidth(480);
        notice.setWrapText(true);
        VBox body = new VBox(10, title, notice, content);
        body.setPadding(new Insets(14));
        pane.setContent(body);
        busy();
        pages.sharing(cloud.id(), this::render, this::report);
        setOnHidden(e -> issued = null);
    }

    private void busy() {
        content.setDisable(true);
        notice.setText("Updating access…");
    }

    private void report(String message) {
        content.setDisable(false);
        notice.setText(message);
        if (isShowing()) getDialogPane().getScene().getWindow().sizeToScene();
    }

    private Button action(String text, Runnable handler) {
        Button button = new Button(text);
        button.setOnAction(
                e -> {
                    busy();
                    handler.run();
                });
        return button;
    }

    private static Role selected(ComboBox<String> roles) {
        return Role.valueOf(roles.getValue().toUpperCase(Locale.ROOT));
    }

    private static Label person(String text) {
        Label name = new Label(text);
        name.setMnemonicParsing(false);
        name.setMaxWidth(Double.MAX_VALUE);
        name.setMinWidth(0);
        name.setTooltip(new Tooltip(text));
        HBox.setHgrow(name, Priority.ALWAYS);
        return name;
    }

    /** Each control captures the revision used to render its member row. */
    private void render(Access access) {
        report("Invitations appear in Cloud pages for 14 days. No email is sent.");
        TextField email = new TextField();
        email.setPromptText("Verified account email");
        email.setAccessibleText("Email address");
        HBox.setHgrow(email, Priority.ALWAYS);
        var role = roles("Invitation role");
        Button send =
                action(
                        "Send",
                        () ->
                                pages.invite(
                                        cloud.id(),
                                        new Invite(email.getText(), selected(role)),
                                        this::render,
                                        this::report));
        send.disableProperty().bind(email.textProperty().isEmpty());
        VBox roster = new VBox(7);
        for (var member : access.members()) {
            if (member.role() == Role.OWNER) continue;
            var choice = roles("Member role");
            choice.getSelectionModel()
                    .select(
                            switch (member.role()) {
                                case VIEWER -> 0;
                                case COMMENTER -> 1;
                                default -> 2;
                            });
            Button save =
                    action(
                            "Apply",
                            () ->
                                    pages.member(
                                            cloud.id(),
                                            member.accountId(),
                                            new Grant(access.revision(), selected(choice)),
                                            this::render,
                                            this::report));
            Button remove =
                    action(
                            "Remove",
                            () ->
                                    pages.member(
                                            cloud.id(),
                                            member.accountId(),
                                            new Grant(access.revision(), null),
                                            this::render,
                                            this::report));
            roster.getChildren()
                    .add(
                            new HBox(
                                    8,
                                    person(
                                            member.name()
                                                    + " · "
                                                    + member.accountId()
                                                            .toString()
                                                            .substring(0, 8)),
                                    choice,
                                    save,
                                    remove));
        }
        for (var invite : access.pending()) {
            Button cancel =
                    action(
                            "Cancel invite",
                            () ->
                                    pages.cancel(
                                            cloud.id(), invite.id(), this::render, this::report));
            roster.getChildren()
                    .add(new HBox(8, person(invite.email() + " · " + invite.role()), cancel));
        }
        if (roster.getChildren().isEmpty())
            roster.getChildren().add(new Label("Only you have membership."));
        ScrollPane scroll = new ScrollPane(roster);
        scroll.setFitToWidth(true);
        scroll.setPrefViewportHeight(110);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        var linkRole = roles("Link role");
        ComboBox<String> duration = new ComboBox<>();
        duration.getItems().addAll("1 day", "7 days", "30 days");
        duration.getSelectionModel().select(1);
        duration.setAccessibleText("Link lifetime");
        Link active = access.link();
        boolean live = active != null;
        if (live)
            linkRole.getSelectionModel()
                    .select(
                            switch (active.role()) {
                                case EDITOR -> 2;
                                case COMMENTER -> 1;
                                default -> 0;
                            });
        Label summary =
                new Label(
                        live
                                ? "Signed-in users with the link · "
                                        + active.role()
                                        + " · Expires "
                                        + active.expires().substring(0, 10)
                                        + " UTC"
                                : "Restricted to members");
        Label hint =
                new Label(
                        "Sign in to QuestBook and paste the link in Cloud pages → Open link."
                                + " Replacing it disables the old link.");
        hint.setWrapText(true);
        Button create =
                action(
                        live ? "Replace link" : "Create link",
                        () -> {
                            int days =
                                    switch (duration.getSelectionModel().getSelectedIndex()) {
                                        case 0 -> 1;
                                        case 1 -> 7;
                                        default -> 30;
                                    };
                            pages.generate(
                                    cloud.id(),
                                    new LinkRequest(selected(linkRole), days),
                                    url -> {
                                        issued = url;
                                        pages.sharing(cloud.id(), this::render, this::report);
                                    },
                                    this::report);
                        });
        var buttons = new HBox(8, linkRole, duration, create);
        if (live)
            buttons.getChildren()
                    .add(
                            action(
                                    "Revoke",
                                    () ->
                                            pages.revoke(
                                                    cloud.id(),
                                                    state -> {
                                                        issued = null;
                                                        render(state);
                                                    },
                                                    this::report)));
        content.getChildren()
                .setAll(
                        heading("Invite people"),
                        new HBox(8, email, role, send),
                        heading("Members and pending invitations"),
                        scroll,
                        new Separator(),
                        heading("General access"),
                        summary,
                        hint,
                        buttons);
        if (live && issued != null) {
            TextField url = new TextField(issued);
            url.setEditable(false);
            HBox.setHgrow(url, Priority.ALWAYS);
            Button copy =
                    action(
                            "Copy link",
                            () -> {
                                ClipboardContent data = new ClipboardContent();
                                data.putString(issued);
                                report(
                                        Clipboard.getSystemClipboard().setContent(data)
                                                ? "Link copied."
                                                : "Select the link and copy it manually.");
                            });
            content.getChildren().add(new HBox(8, url, copy));
            report("Copy this link before closing. Only its hash is stored.");
        } else if (live) report("To get a new URL, replace the current link.");
        if (isShowing()) getDialogPane().getScene().getWindow().sizeToScene();
    }

    ShareDialog(Window owner, Page page) {
        this(owner, page, SharingService.LOCAL.access(page.getId()));
    }

    ShareDialog(Window owner, Page page, PageAccess permissions) {
        initOwner(owner);
        setTitle("Share page");
        DialogPane pane = getDialogPane();
        pane.getStylesheets().add(ShareDialog.class.getResource("/style.css").toExternalForm());
        pane.getStyleClass().add("share-dialog");
        pane.setPrefWidth(470);
        pane.getButtonTypes().add(ButtonType.CLOSE);
        Label title = new Label("Share “" + page.getName() + "”", new FontIcon(Feather.SHARE_2));
        title.getStyleClass().add("share-heading");
        title.setMaxWidth(422);
        title.setMnemonicParsing(false);
        Label status =
                new Label(
                        switch (permissions.scope()) {
                            case LOCAL ->
                                    "Local page · Sign in and upload this page under Account →"
                                            + " Cloud pages, then choose Share on the cloud copy.";
                            case OWNED ->
                                    "Owned page · Sharing tools are offline. Changes here are"
                                            + " previews only.";
                            case SHARED ->
                                    "Shared page · "
                                            + permissions.role()
                                            + ". Only the owner can manage access.";
                        });
        boolean readOnly =
                permissions.scope() != PageAccess.Scope.LOCAL && !permissions.canManage();
        status.setWrapText(true);
        TextField people = new TextField();
        people.setPromptText("Add people by email");
        people.setAccessibleText("Email address");
        people.setDisable(true);
        people.setMinWidth(0);
        HBox.setHgrow(people, Priority.ALWAYS);
        Button send = new Button("Send");
        send.setDisable(true);
        HBox invite = new HBox(8, people, roles("Invitation role"), send);
        invite.setAlignment(Pos.CENTER_LEFT);
        invite.setDisable(readOnly);
        ComboBox<String> access = new ComboBox<>();
        access.setAccessibleText("General access");
        access.getItems().addAll("Restricted", "Signed-in users with the link");
        access.getSelectionModel()
                .select(permissions.visibility() == PageAccess.Visibility.RESTRICTED ? 0 : 1);
        access.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(access, Priority.ALWAYS);
        ComboBox<String> role = roles("Link role");
        role.disableProperty().bind(access.valueProperty().isEqualTo("Restricted"));
        HBox linkOptions = new HBox(8, access, role);
        linkOptions.setDisable(readOnly);
        Button copy = new Button("Copy link", new FontIcon(Feather.LINK));
        copy.setDisable(true);
        VBox body =
                new VBox(
                        12,
                        title,
                        status,
                        new Separator(),
                        heading("Invite people"),
                        invite,
                        heading("General access"),
                        linkOptions,
                        copy);
        body.setPadding(new Insets(16, 16, 0, 16));
        pane.setContent(body);
    }

    private static Label heading(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("share-label");
        return label;
    }

    private static ComboBox<String> roles(String label) {
        ComboBox<String> roles = new ComboBox<>();
        roles.getItems().addAll("Viewer", "Commenter", "Editor");
        roles.setAccessibleText(label);
        roles.getSelectionModel().selectFirst();
        return roles;
    }
}
