package irlquestbook.view;

import irlquestbook.model.Page;

import javafx.geometry.*;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.Window;

import org.kordamp.ikonli.feather.Feather;
import org.kordamp.ikonli.javafx.FontIcon;

/** Local preview only. No recipients or permissions leave the dialog. */
final class ShareDialog extends Dialog<Void> {
    ShareDialog(Window owner, Page page) {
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
                        "Preview only. Invitations and links are unavailable. Your page stays"
                                + " private.");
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
        ComboBox<String> access = new ComboBox<>();
        access.setAccessibleText("General access");
        access.getItems().addAll("Restricted", "Anyone with the link");
        access.getSelectionModel().selectFirst();
        access.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(access, Priority.ALWAYS);
        ComboBox<String> role = roles("Link role");
        role.disableProperty().bind(access.valueProperty().isEqualTo("Restricted"));
        HBox permissions = new HBox(8, access, role);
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
                        permissions,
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
