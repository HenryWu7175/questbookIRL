package irlquestbook.view;

import irlquestbook.model.QuestBook;
import irlquestbook.service.*;
import irlquestbook.service.AuthService.Action;
import irlquestbook.shared.Limits;

import javafx.geometry.*;
import javafx.scene.control.*;
import javafx.scene.layout.*;

import org.kordamp.ikonli.feather.Feather;
import org.kordamp.ikonli.javafx.FontIcon;

import java.util.EnumMap;

/** Private account sections and the browser sign-in entry points. */
final class AccountView extends StackPane {
    private final AuthService auth;
    private final QuestBook local;
    private final AccountService accounts;
    private final ScrollPane scroll = new ScrollPane();
    private final Runnable close;
    private final VBox body = new VBox(16);
    private final VBox navigation = new VBox(8);

    private enum Section {
        PROFILE("Profile", Feather.USER),
        CLOUD_PAGES("Cloud pages", Feather.CLOUD),
        SECURITY("Security", Feather.SHIELD),
        DEVICES("Devices", Feather.MONITOR),
        PRIVACY("Privacy", Feather.LOCK);

        final String title;
        final Feather symbol;

        Section(String title, Feather symbol) {
            this.title = title;
            this.symbol = symbol;
        }
    }

    private final EnumMap<Section, Button> tabs = new EnumMap<>(Section.class);
    private Section selected = Section.PROFILE;

    AccountView(QuestBook local, AuthService auth, AccountService accounts, Runnable close) {
        this.local = local;
        this.auth = auth;
        this.accounts = accounts;
        this.close = close;
        scroll.getStyleClass().add("account-view");
        scroll.setFitToWidth(true);
        scroll.setFitToHeight(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        body.setMaxWidth(540);
        body.setPadding(new Insets(26));
        StackPane frame = new StackPane(body);
        StackPane.setAlignment(body, Pos.TOP_CENTER);
        scroll.setContent(frame);
        getChildren().addAll(scroll, QuestBookView.exitButton("Exit account", close));
        navigation.getStyleClass().addAll("sidebar", "account-navigation");
        navigation.setPadding(new Insets(24, 12, 12, 12));
        navigation.getChildren().add(label("Account", "profile-value"));
        for (Section section : Section.values()) {
            Button tab =
                    button(
                            section.title,
                            () -> {
                                selected = section;
                                showSection();
                                if (section == Section.DEVICES
                                        && auth instanceof CloudAccount cloud) cloud.refresh(true);
                            });
            tab.setGraphic(new FontIcon(section.symbol));
            tab.setMaxWidth(Double.MAX_VALUE);
            tab.setAlignment(Pos.CENTER_LEFT);
            tabs.put(section, tab);
            navigation.getChildren().add(tab);
        }
        sceneProperty()
                .addListener(
                        (observable, previous, current) ->
                                auth.listen(current == null ? null : this::showSection));
        showSection();
    }

    private static Button button(String text, Runnable action) {
        Button button = new Button(text);
        button.getStyleClass().addAll("profile-action", "clickable");
        button.setOnAction(e -> action.run());
        return button;
    }

    private static Label label(String text, String style) {
        Label label = new Label(text);
        label.setWrapText(true);
        label.getStyleClass().add(style);
        return label;
    }

    private static Button iconButton(
            Feather icon, String description, String style, Runnable action) {
        Button control = button("", action);
        control.setGraphic(new FontIcon(icon));
        control.setAccessibleText(description);
        control.setTooltip(new Tooltip(description));
        control.getStyleClass().add(style);
        return control;
    }

    private HBox header(String title) {
        HBox top = new HBox(12, label(title, "profile-title"));
        top.setAlignment(Pos.CENTER_LEFT);
        body.getChildren().setAll(top);
        scroll.setVvalue(0);
        return top;
    }

    VBox navigation() {
        return navigation;
    }

    /** Apply the same guest gate before rendering any private section. */
    private void showSection() {
        // A device list refresh must not close an in-progress cloud draft.
        if (selected == Section.CLOUD_PAGES
                && body.getChildren().stream()
                        .anyMatch(
                                node ->
                                        node instanceof CloudPagesView pages
                                                && pages.belongsTo(auth.currentUser()))) return;
        tabs.forEach(
                (section, tab) -> {
                    tab.getStyleClass().remove("profile-primary");
                    if (section == selected) tab.getStyleClass().add("profile-primary");
                });
        header(selected.title);
        if (!auth.message().isBlank())
            body.getChildren().add(label(auth.message(), "profile-muted"));
        if (auth.busy()) {
            if (auth.canCancel()) body.getChildren().add(button("Cancel", auth::cancel));
            return;
        }
        var user = auth.currentUser();
        if (user.isEmpty()) {
            Button sign = button("Sign in", () -> flow(Action.SIGN_IN));
            sign.getStyleClass().add("profile-primary");
            body.getChildren()
                    .addAll(
                            label("Sign in to view this content", "profile-label"),
                            new FlowPane(
                                    8,
                                    8,
                                    sign,
                                    button("Create account", () -> flow(Action.REGISTER))));
            return;
        }
        if (selected == Section.PROFILE) {
            profile();
            return;
        }
        if (selected == Section.SECURITY) {
            body.getChildren()
                    .addAll(
                            label("Google Authenticator", "profile-value"),
                            label(
                                    "Required for account setup and every sign-in."
                                        + " Keep your authenticator available. Losing it"
                                        + " can permanently lock you out.",
                                    "profile-muted"),
                            providerAction("Change password", Action.PASSWORD));
            return;
        }
        if (!(auth instanceof CloudAccount cloud)) return;
        if (selected == Section.CLOUD_PAGES) {
            body.getChildren().add(new CloudPagesView(local, cloud));
            return;
        }
        if (selected == Section.DEVICES) {
            body.getChildren().add(label("Active sessions", "profile-value"));
            for (var device : cloud.devices()) {
                VBox tile =
                        new VBox(
                                8,
                                label(
                                        device.name() + (device.current() ? " · This device" : ""),
                                        "profile-label"),
                                label(
                                        "Signed in "
                                                + device.created()
                                                + " · Expires "
                                                + device.expires(),
                                        "profile-muted"),
                                device.current()
                                        ? providerAction("Sign out", Action.SIGN_OUT)
                                        : button(
                                                "Sign out device",
                                                () -> cloud.revoke(device.id())));
                tile.getStyleClass().add("profile-card");
                body.getChildren().add(tile);
            }
        } else if (selected == Section.PRIVACY) {
            body.getChildren()
                    .addAll(
                            label("Your cloud data", "profile-value"),
                            label(
                                    "Export your profile and device list as JSON. Local quests and"
                                            + " credentials are excluded.",
                                    "profile-muted"),
                            button(
                                    "Export account data",
                                    () -> {
                                        var chooser = new javafx.stage.FileChooser();
                                        chooser.setInitialFileName("questbook-account.json");
                                        chooser.getExtensionFilters()
                                                .add(
                                                        new javafx.stage.FileChooser
                                                                .ExtensionFilter("JSON", "*.json"));
                                        var file = chooser.showSaveDialog(getScene().getWindow());
                                        if (file != null) cloud.export(file.toPath());
                                    }),
                            new Separator(),
                            label("Delete account", "profile-value"),
                            label(
                                    "Deletion permanently removes your account and cloud pages and ends all"
                                        + " sessions. Your local book stays on this device. Confirm"
                                        + " in your browser with a new authenticator code.",
                                    "profile-muted"),
                            providerAction("Review account deletion", Action.DELETE));
        }
    }

    private void profile() {
        var profile = accounts.profile(auth.currentUser());
        Label avatar = new Label("", AvatarView.icon(profile.avatar()));
        avatar.getStyleClass().add("profile-avatar");
        avatar.setMinSize(54, 54);
        avatar.setAlignment(Pos.CENTER);
        Label name = label(profile.name(), "profile-value");
        name.setMnemonicParsing(false);
        name.setMaxWidth(210);
        name.setWrapText(false);
        name.setTooltip(new Tooltip(profile.name()));
        VBox identity =
                new VBox(
                        4,
                        name,
                        label(
                                auth instanceof CloudAccount cloud ? cloud.email() : "Signed in",
                                "profile-muted"));
        HBox.setHgrow(identity, Priority.ALWAYS);
        Button edit = button("Edit profile", this::editProfile);
        edit.setDisable(!(auth instanceof CloudAccount));
        HBox row = new HBox(12, avatar, identity, edit);
        row.setAlignment(Pos.CENTER_LEFT);
        row.getStyleClass().add("profile-card");
        body.getChildren()
                .addAll(
                        row,
                        label("Session", "profile-label"),
                        providerAction("Sign out", Action.SIGN_OUT));
    }

    /** Profile changes retain the avatar selected in its dedicated view. */
    private void editProfile() {
        if (!(auth instanceof CloudAccount cloud)) return;
        var user = auth.currentUser();
        if (user.isEmpty()) return;
        var current = accounts.profile(user);
        header("Edit profile");
        TextField name = new TextField(current.name());
        name.setAccessibleText("Display name");
        EditorLimits.name(name);
        Button save =
                button(
                        "Save profile",
                        () -> {
                            if (auth.currentUser().equals(user))
                                cloud.update(name.getText(), current.avatar());
                        });
        save.getStyleClass().add("profile-primary");
        save.disableProperty()
                .bind(
                        javafx.beans.binding.Bindings.createBooleanBinding(
                                () ->
                                        name.getText().isBlank()
                                                || name.getText()
                                                                .codePointCount(0, name.getLength())
                                                        > Limits.MAX_NAME,
                                name.textProperty()));
        body.getChildren()
                .addAll(
                        label("Display name", "profile-label"),
                        name,
                        new FlowPane(8, 8, save, button("Cancel", this::showSection)));
    }

    /** Open the system browser so the desktop never handles a password. */
    private void flow(Action action) {
        String title =
                switch (action) {
                    case SIGN_IN -> "Sign in";
                    case REGISTER -> "Create account";
                    default -> throw new IllegalArgumentException();
                };
        HBox top = header(title);
        top.getChildren()
                .addFirst(
                        iconButton(
                                Feather.ARROW_LEFT,
                                "Back to " + selected.title,
                                "account-back",
                                this::showSection));
        String help =
                switch (action) {
                    case SIGN_IN ->
                            "Sign in with a verified email address. Your questbook stays on this"
                                    + " device.";
                    case REGISTER ->
                            "Create an account and verify your email before signing in. Your local"
                                    + " pages stay private.";

                    default -> throw new IllegalArgumentException();
                };
        body.getChildren()
                .addAll(
                        label(help, "profile-label"),
                        label(
                                auth.available(action)
                                        ? "Continue securely in your browser."
                                        : "Cloud accounts are unavailable in this build. No"
                                                + " information will be sent.",
                                "profile-muted"),
                        providerAction("Continue in browser", action));
        body.getChildren()
                .add(
                        label(
                                "Google Authenticator is required during setup and every time you"
                                        + " sign in.",
                                "profile-muted"));
        body.getChildren().add(button("Continue as guest", close));
    }

    private Button providerAction(String text, Action action) {
        Button button =
                button(
                        text,
                        () -> {
                            auth.start(action);
                            showSection();
                        });
        button.setDisable(!auth.available(action));
        return button;
    }
}
