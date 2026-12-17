package irlquestbook.view;

import irlquestbook.model.UserProfile;
import irlquestbook.service.*;
import irlquestbook.service.AuthService.Action;
import irlquestbook.shared.Limits;
import irlquestbook.shared.Profile.Avatar;

import javafx.geometry.*;
import javafx.scene.control.*;
import javafx.scene.layout.*;

import org.kordamp.ikonli.feather.Feather;
import org.kordamp.ikonli.javafx.FontIcon;

import java.util.Locale;

/** In-app account pages. The guest editor writes only to the local player profile. */
final class AccountView extends ScrollPane {
    private final AuthService auth;
    private final AccountService accounts;
    private final UserProfile guest;
    private final Runnable close;
    private final VBox body = new VBox(16);
    private final CheckBox remember = new CheckBox("Remember me on this device");

    AccountView(
            UserProfile guest,
            AuthService auth,
            AccountService accounts,
            Runnable close,
            boolean edit) {
        this.guest = guest;
        this.auth = auth;
        this.accounts = accounts;
        this.close = close;
        getStyleClass().add("account-view");
        setFitToWidth(true);
        setFitToHeight(true);
        setHbarPolicy(ScrollBarPolicy.NEVER);
        body.setMaxWidth(540);
        body.setPadding(new Insets(26));
        StackPane frame = new StackPane(body);
        StackPane.setAlignment(body, Pos.TOP_CENTER);
        setContent(frame);
        sceneProperty()
                .addListener(
                        (observable, previous, current) ->
                                auth.listen(current == null ? null : this::overview));
        if (edit && auth.currentUser().isEmpty()) editProfile();
        else overview();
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

    static FontIcon icon(Avatar avatar) {
        return new FontIcon(Feather.valueOf(avatar.name()));
    }

    private void header(String title, boolean home) {
        Region gap = new Region();
        HBox.setHgrow(gap, Priority.ALWAYS);
        HBox top =
                new HBox(
                        8,
                        label(title, "profile-title"),
                        gap,
                        home
                                ? button("Back to quests", close)
                                : button("Back to account", this::overview));
        top.setAlignment(Pos.CENTER_LEFT);
        body.getChildren().setAll(top);
        setVvalue(0);
    }

    private VBox metric(String name, String value) {
        VBox tile = new VBox(4, label(value, "profile-value"), label(name, "profile-muted"));
        tile.getStyleClass().add("profile-card");
        tile.setMaxWidth(Double.MAX_VALUE);
        tile.setPrefWidth(1);
        HBox.setHgrow(tile, Priority.ALWAYS);
        return tile;
    }

    private void overview() {
        header("Account", true);
        var user = auth.currentUser();
        boolean local = user.isEmpty();
        var profile = accounts.profile(user);
        Label avatar = new Label("", icon(profile.avatar()));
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
                        label(local ? "Guest  ·  This device" : "Signed in", "profile-muted"));
        HBox.setHgrow(identity, Priority.ALWAYS);
        Button edit = button("Edit profile", this::editProfile);
        edit.setDisable(!local);
        HBox row = new HBox(12, avatar, identity, edit);
        row.setAlignment(Pos.CENTER_LEFT);
        row.getStyleClass().add("profile-card");
        long level = 1 + profile.xp() / Limits.XP_PER_LEVEL;
        HBox stats =
                new HBox(
                        9,
                        metric("Pages", String.valueOf(profile.pages())),
                        metric("Quests finished", profile.completed() + " / " + profile.quests()),
                        metric("Lifetime XP", String.format("%,d", profile.xp())));
        body.getChildren().add(row);
        if (local)
            body.getChildren()
                    .addAll(
                            label(
                                    "Level "
                                            + level
                                            + "   ·   "
                                            + profile.xp() % Limits.XP_PER_LEVEL
                                            + " / "
                                            + Limits.XP_PER_LEVEL
                                            + " XP",
                                    "profile-label"),
                            stats,
                            new Separator());
        if (!auth.message().isBlank())
            body.getChildren().add(label(auth.message(), "profile-muted"));
        if (auth.busy()) {
            if (auth.canCancel()) body.getChildren().add(button("Cancel", auth::cancel));
            return;
        }
        if (local) {
            Button sign = button("Sign in", () -> flow(Action.SIGN_IN));
            sign.getStyleClass().add("profile-primary");
            body.getChildren()
                    .addAll(
                            label("Cloud account", "profile-label"),
                            label(
                                    "Your quests and progress stay on this device. You can keep"
                                            + " playing offline without an account.",
                                    "profile-muted"),
                            new FlowPane(
                                    8,
                                    8,
                                    sign,
                                    button("Create account", () -> flow(Action.REGISTER)),
                                    button("Recover account", () -> flow(Action.RECOVER))));
            if (auth.available(Action.RESTORE))
                body.getChildren().add(providerAction("Resume saved session", Action.RESTORE));
            if (!auth.available(Action.SIGN_IN))
                body.getChildren()
                        .add(label("Cloud sign-in is unavailable in this build.", "profile-muted"));
        } else {
            body.getChildren()
                    .addAll(
                            label("Session", "profile-label"),
                            providerAction("Sign out", Action.SIGN_OUT));
        }
    }

    /** Changes are staged until Save, so Back and Escape leave the original profile intact. */
    private void editProfile() {
        header("Edit local profile", false);
        TextField name = new TextField(guest.getUsername());
        name.setAccessibleText("Display name");
        EditorLimits.name(name);
        ToggleGroup avatars = new ToggleGroup();
        HBox choices = new HBox(10);
        for (Avatar avatar : Avatar.values()) {
            ToggleButton choice = new ToggleButton("", icon(avatar));
            String title = avatar.name().toLowerCase(Locale.ROOT);
            choice.setAccessibleText(title);
            choice.setTooltip(new Tooltip(title));
            choice.setUserData(avatar);
            choice.setToggleGroup(avatars);
            choice.setSelected(avatar == guest.avatarProperty().get());
            choice.getStyleClass().addAll("avatar-choice", "clickable");
            choices.getChildren().add(choice);
        }
        Button save =
                button(
                        "Save profile",
                        () -> {
                            if (auth.currentUser().isPresent()) return;
                            guest.update(
                                    name.getText(),
                                    (Avatar) avatars.getSelectedToggle().getUserData());
                            overview();
                        });
        save.getStyleClass().add("profile-primary");
        save.disableProperty()
                .bind(
                        javafx.beans.binding.Bindings.createBooleanBinding(
                                () ->
                                        name.getText().isBlank()
                                                || name.getText()
                                                                .codePointCount(0, name.getLength())
                                                        > Limits.MAX_NAME
                                                || avatars.getSelectedToggle() == null,
                                name.textProperty(),
                                avatars.selectedToggleProperty()));
        body.getChildren()
                .addAll(
                        label("Display name", "profile-label"),
                        name,
                        label("Avatar", "profile-label"),
                        choices,
                        label(
                                "These preferences are saved with your local questbook.",
                                "profile-muted"),
                        save);
    }

    /** Open the system browser so the desktop never handles a password. */
    private void flow(Action action) {
        String title =
                switch (action) {
                    case SIGN_IN -> "Sign in";
                    case REGISTER -> "Create account";
                    case RECOVER -> "Recover account";
                    default -> throw new IllegalArgumentException();
                };
        header(title, false);
        String help =
                switch (action) {
                    case SIGN_IN ->
                            "Sign in with a verified email address. Your questbook stays on this"
                                + " device.";
                    case REGISTER ->
                            "Create an account and verify your email before signing in. Your local"
                                + " pages stay private.";
                    case RECOVER ->
                            "Use your verified email address to request a password reset. Local"
                                    + " guest profiles have no password.";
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
        if (action != Action.RECOVER && auth.available(Action.RESTORE)) {
            remember.setStyle("-fx-text-fill: #c8d5e8;");
            body.getChildren().add(remember);
        }
        if (action != Action.RECOVER && auth.available(Action.GOOGLE))
            body.getChildren().add(providerAction("Continue with Google", Action.GOOGLE));
        if (action == Action.SIGN_IN)
            body.getChildren().add(button("Forgot password?", () -> flow(Action.RECOVER)));
        body.getChildren().add(button("Continue as guest", close));
    }

    private Button providerAction(String text, Action action) {
        Button button =
                button(
                        text,
                        () -> {
                            auth.start(action, remember.isSelected());
                            overview();
                        });
        button.setDisable(!auth.available(action));
        return button;
    }
}
