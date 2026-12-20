package irlquestbook.view;

import irlquestbook.model.UserProfile;
import irlquestbook.service.*;
import irlquestbook.shared.Profile.Avatar;

import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;

import org.kordamp.ikonli.feather.Feather;
import org.kordamp.ikonli.javafx.FontIcon;

import java.util.Locale;
import java.util.function.Consumer;

/** Preview a new avatar without modifying either profile until the user saves it. */
final class AvatarView extends StackPane {
    private final UserProfile guest;
    private final AuthService auth;
    private final AccountService accounts;
    private final VBox body = new VBox(18);

    AvatarView(UserProfile guest, AuthService auth, AccountService accounts, Runnable close) {
        this.guest = guest;
        this.auth = auth;
        this.accounts = accounts;
        getStyleClass().add("avatar-view");
        body.setMaxWidth(480);
        body.setMaxHeight(Region.USE_PREF_SIZE);
        body.setAlignment(Pos.CENTER);
        getChildren().addAll(body, QuestBookView.exitButton("Exit avatar", close));
        sceneProperty()
                .addListener(
                        (observable, previous, current) ->
                                auth.listen(current == null ? null : this::render));
        render();
    }

    /** Keep a pending selection isolated from account changes and remote sign-out. */
    private void render() {
        Label title = new Label("Avatar");
        title.getStyleClass().add("profile-title");
        body.getChildren().setAll(title);
        if (!auth.message().isBlank()) {
            Label status = new Label(auth.message());
            status.setWrapText(true);
            status.getStyleClass().add("profile-muted");
            body.getChildren().add(status);
        }
        if (auth.busy()) return;
        var user = auth.currentUser();
        var profile = accounts.profile(user);
        body.getChildren()
                .add(
                        editor(
                                profile.avatar(),
                                user.isEmpty(),
                                avatar -> {
                                    if (!auth.currentUser().equals(user)) return;
                                    if (user.isEmpty()) {
                                        guest.update(guest.getUsername(), avatar);
                                        render();
                                    } else if (auth instanceof CloudAccount cloud)
                                        cloud.update(profile.name(), avatar);
                                }));
    }

    private VBox editor(Avatar current, boolean local, Consumer<Avatar> save) {
        Label preview = new Label("", icon(current));
        preview.getStyleClass().addAll("profile-avatar", "avatar-preview");
        preview.setAlignment(Pos.CENTER);
        preview.setMinSize(84, 84);
        Label scope = new Label(local ? "Saved on this device" : "Saved to your cloud profile");
        scope.getStyleClass().add("profile-muted");

        ToggleGroup group = new ToggleGroup();
        FlowPane choices = new FlowPane(10, 10);
        choices.setAlignment(Pos.CENTER);
        for (Avatar avatar : Avatar.values()) {
            ToggleButton choice = new ToggleButton("", icon(avatar));
            String title = avatar.name().toLowerCase(Locale.ROOT);
            choice.setAccessibleText(title);
            choice.setTooltip(new Tooltip(title));
            choice.setUserData(avatar);
            choice.setToggleGroup(group);
            choice.setSelected(avatar == current);
            choice.getStyleClass().addAll("avatar-choice", "clickable");
            choices.getChildren().add(choice);
        }
        Button apply = new Button("Save avatar");
        apply.getStyleClass().addAll("profile-action", "profile-primary", "clickable");
        apply.setDisable(true);
        group.selectedToggleProperty()
                .addListener(
                        (observable, previous, next) -> {
                            Avatar selected = next == null ? current : (Avatar) next.getUserData();
                            preview.setGraphic(icon(selected));
                            apply.setDisable(selected == current);
                        });
        apply.setOnAction(event -> save.accept((Avatar) group.getSelectedToggle().getUserData()));
        VBox card = new VBox(18, preview, choices, scope, apply);
        card.setAlignment(Pos.CENTER);
        card.getStyleClass().add("profile-card");
        return card;
    }

    static FontIcon icon(Avatar avatar) {
        return new FontIcon(Feather.valueOf(avatar.name()));
    }
}
