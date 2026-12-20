package irlquestbook.view;

import irlquestbook.model.UserProfile;
import irlquestbook.service.*;
import irlquestbook.shared.Profile.Avatar;

import javafx.geometry.*;
import javafx.scene.control.*;
import javafx.scene.layout.*;

import org.kordamp.ikonli.feather.Feather;
import org.kordamp.ikonli.javafx.FontIcon;

import java.util.*;

/** Edit a private preview. Changing categories never writes to the guest or cloud profile. */
final class AvatarView extends StackPane {
    private enum Category {
        ICONS("Profile icons", Feather.USER, "Choose the icon that represents you in QuestBook."),
        HATS("Hats", Feather.LAYERS, "Hats sit above your profile icon."),
        RINGS(
                "Profile icon rings",
                Feather.CIRCLE,
                "Rings frame the outside of your profile icon."),
        EFFECTS("Quest completion effects", Feather.ZAP, "Effects play when you complete a quest."),
        THEMES("App color themes", Feather.DROPLET, "Themes change the colors of the app.");

        final String title;
        final Feather symbol;
        final String description;

        Category(String title, Feather symbol, String description) {
            this.title = title;
            this.symbol = symbol;
            this.description = description;
        }
    }

    private final UserProfile guest;
    private final AuthService auth;
    private final AccountService accounts;
    private final VBox navigation = new VBox(8);
    private final Map<Category, Button> tabs = new EnumMap<>(Category.class);
    private final Label title = label("", "profile-title");
    private final Label description = label("", "avatar-description");
    private final Label preview = label("", "avatar-preview");
    private final Label name = label("", "avatar-name");
    private final Label caption = label("", "avatar-caption");
    private final Label scope = label("", "avatar-scope");
    private final Button save = new Button("Save avatar");
    private final HBox choices = new HBox(10);
    private final StackPane collection = new StackPane();
    private final ToggleGroup icons = new ToggleGroup();
    private Optional<UUID> owner;
    private Avatar original;
    private Avatar selected;

    AvatarView(UserProfile guest, AuthService auth, AccountService accounts, Runnable close) {
        this.guest = guest;
        this.auth = auth;
        this.accounts = accounts;
        getStyleClass().add("avatar-view");
        navigation.getStyleClass().addAll("sidebar", "avatar-navigation");
        navigation.setPadding(new Insets(24, 12, 12, 12));
        navigation.getChildren().add(label("Avatar", "profile-value"));
        for (Category category : Category.values()) {
            Button tab = new Button(category.title, new FontIcon(category.symbol));
            tab.getStyleClass().addAll("profile-action", "clickable");
            tab.setMaxWidth(Double.MAX_VALUE);
            tab.setAlignment(Pos.CENTER_LEFT);
            tab.setWrapText(true);
            tab.setOnAction(event -> show(category));
            tabs.put(category, tab);
            navigation.getChildren().add(tab);
        }

        buildChoices();
        description.setWrapText(true);
        VBox body = new VBox(18, title, description, previewCard(), collection);
        body.setMaxWidth(760);
        body.setPadding(new Insets(28, 32, 24, 32));
        title.setPadding(new Insets(0, 42, 0, 0));
        title.setWrapText(true);
        VBox.setMargin(description, new Insets(-12, 0, 4, 0));
        StackPane frame = new StackPane(body);
        StackPane.setAlignment(body, Pos.TOP_CENTER);
        ScrollPane scroll = new ScrollPane(frame);
        scroll.getStyleClass().add("avatar-scroll");
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);

        save.getStyleClass()
                .addAll("profile-action", "profile-primary", "avatar-save", "clickable");
        save.setOnAction(event -> save());
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox footer = new HBox(12, scope, spacer, save);
        footer.getStyleClass().add("avatar-footer");
        footer.setAlignment(Pos.CENTER_LEFT);
        BorderPane layout = new BorderPane(scroll);
        layout.setBottom(footer);
        getChildren().addAll(layout, QuestBookView.exitButton("Exit avatar", close));
        var notice = new AccountNotice(this, auth, this::refresh);
        StackPane.setMargin(notice, new Insets(16, 16, 88, 16));
        show(Category.ICONS);
        refresh();
    }

    VBox navigation() {
        return navigation;
    }

    private static Label label(String text, String style) {
        Label label = new Label(text);
        label.getStyleClass().add(style);
        return label;
    }

    /** The preview stays visible across categories, independent of which collection is open. */
    private HBox previewCard() {
        preview.getStyleClass().add("profile-avatar");
        preview.setAlignment(Pos.CENTER);
        preview.setMinSize(88, 88);
        preview.setMaxSize(88, 88);
        name.setMinWidth(0);
        name.setMnemonicParsing(false);
        VBox details = new VBox(4, label("PROFILE PREVIEW", "avatar-eyebrow"), name, caption);
        details.setMinWidth(0);
        HBox.setHgrow(details, Priority.ALWAYS);
        HBox card = new HBox(22, preview, details);
        card.setAlignment(Pos.CENTER_LEFT);
        card.getStyleClass().add("avatar-card");
        return card;
    }

    /** Only the existing built-in profile icons have a selectable, persisted value. */
    private void buildChoices() {
        for (Avatar avatar : Avatar.values()) {
            ToggleButton choice = new ToggleButton(displayName(avatar), icon(avatar));
            choice.setContentDisplay(ContentDisplay.TOP);
            choice.setAccessibleText(avatar.name().toLowerCase(Locale.ROOT));
            choice.setToggleGroup(icons);
            choice.setUserData(avatar);
            choice.setMaxWidth(Double.MAX_VALUE);
            choice.setPrefWidth(0);
            choice.setMinWidth(0);
            HBox.setHgrow(choice, Priority.ALWAYS);
            choice.getStyleClass().addAll("avatar-choice", "clickable");
            choice.setOnAction(event -> select(avatar));
            choices.getChildren().add(choice);
        }
    }

    private void show(Category category) {
        tabs.forEach(
                (key, tab) -> {
                    tab.getStyleClass().remove("profile-primary");
                    if (key == category) tab.getStyleClass().add("profile-primary");
                });
        title.setText(category.title);
        description.setText(category.description);
        if (category == Category.ICONS) {
            collection.getChildren().setAll(choices);
        } else {
            Label empty =
                    label(
                            "No " + category.title.toLowerCase(Locale.ROOT) + " available yet.",
                            "avatar-empty");
            empty.setMaxWidth(Double.MAX_VALUE);
            empty.setAlignment(Pos.CENTER);
            collection.getChildren().setAll(empty);
        }
    }

    /** Keep unsaved choices on a failed save, but never transfer them to a different account. */
    private void refresh() {
        var user = auth.currentUser();
        var profile = accounts.profile(user);
        if (!user.equals(owner) || original != profile.avatar()) selected = profile.avatar();
        owner = user;
        original = profile.avatar();
        name.setText(profile.name());
        choices.setDisable(auth.busy());
        select(selected);
    }

    private void select(Avatar avatar) {
        selected = avatar;
        for (Toggle toggle : icons.getToggles()) {
            if (toggle.getUserData() == avatar) icons.selectToggle(toggle);
        }
        preview.setGraphic(icon(avatar));
        caption.setText(displayName(avatar) + " icon");
        scope.setText(
                (selected == original ? "" : "Unsaved changes  ·  ")
                        + (owner.isEmpty() ? "Local profile" : "Cloud profile"));
        save.setDisable(auth.busy() || selected == original);
    }

    private void save() {
        if (!auth.currentUser().equals(owner) || auth.busy()) return;
        if (owner.isEmpty()) {
            guest.update(guest.getUsername(), selected);
            refresh();
        } else if (auth instanceof CloudAccount cloud) {
            cloud.update(accounts.profile(owner).name(), selected);
        }
    }

    private static String displayName(Avatar avatar) {
        return avatar.name().charAt(0) + avatar.name().substring(1).toLowerCase(Locale.ROOT);
    }

    static FontIcon icon(Avatar avatar) {
        return new FontIcon(Feather.valueOf(avatar.name()));
    }
}
