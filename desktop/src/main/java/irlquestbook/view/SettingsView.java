package irlquestbook.view;

import irlquestbook.service.DesktopSettings;
import irlquestbook.service.DesktopSettings.Option;

import javafx.geometry.*;
import javafx.scene.control.*;
import javafx.scene.layout.*;

import org.kordamp.ikonli.feather.Feather;
import org.kordamp.ikonli.javafx.FontIcon;

import java.io.IOException;
import java.util.*;

/** Local preferences are staged across categories until the user explicitly saves them. */
final class SettingsView extends StackPane {
    private enum Section {
        MAP("Quest map", Feather.MAP, "Choose what you see while exploring a page."),
        CONTROLS(
                "Controls",
                Feather.MOUSE_POINTER,
                "Adjust how the mouse wheel and trackpad zoom the map."),
        EDITING("Editing", Feather.EDIT_2, "Protect your layout from accidental changes."),
        SHORTCUTS("Shortcuts", Feather.COMMAND, "Quick reference for the quest map.");
        final String title, help;
        final Feather icon;

        Section(String title, Feather icon, String help) {
            this.title = title;
            this.icon = icon;
            this.help = help;
        }
    }

    private final DesktopSettings settings;
    private final Runnable apply;
    private final VBox navigation = new VBox(8);
    private final VBox body = new VBox(14);
    private final ScrollPane scroll = new ScrollPane();
    private final Map<Section, Button> tabs = new EnumMap<>(Section.class);
    private final Map<Option, CheckBox> switches = new EnumMap<>(Option.class);
    private final Button save = new Button("Save settings");
    private final Button reset = new Button("Restore defaults");
    private final Label status = label("", "settings-status");

    SettingsView(DesktopSettings settings, Runnable apply, Runnable close) {
        this.settings = settings;
        this.apply = apply;
        getStyleClass().add("settings-view");
        navigation.getStyleClass().addAll("sidebar", "settings-navigation");
        navigation.setPadding(new Insets(24, 12, 12, 12));
        navigation.getChildren().add(label("Settings", "profile-value"));
        for (Section section : Section.values()) {
            Button tab = new Button(section.title, new FontIcon(section.icon));
            tab.getStyleClass().addAll("profile-action", "clickable");
            tab.setAlignment(Pos.CENTER_LEFT);
            tab.setMaxWidth(Double.MAX_VALUE);
            tab.setOnAction(event -> show(section));
            tabs.put(section, tab);
            navigation.getChildren().add(tab);
        }
        for (Option option : Option.values()) {
            CheckBox toggle = new CheckBox();
            toggle.getStyleClass().addAll("settings-switch", "clickable");
            toggle.setUserData(option);
            toggle.setOnAction(event -> updateFooter());
            switches.put(option, toggle);
        }
        switches.get(Option.REVERSE_ZOOM)
                .disableProperty()
                .bind(switches.get(Option.WHEEL_ZOOM).selectedProperty().not());

        body.setMaxWidth(760);
        body.setPadding(new Insets(28, 32, 24, 32));
        StackPane frame = new StackPane(body);
        scroll.setContent(frame);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.getStyleClass().add("settings-scroll");

        reset.getStyleClass().addAll("profile-action", "clickable");
        reset.setOnAction(event -> load(DesktopSettings.defaults()));
        save.getStyleClass()
                .addAll("profile-action", "profile-primary", "settings-save", "clickable");
        save.setOnAction(event -> save());
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox footer = new HBox(14, reset, spacer, status, save);
        footer.getStyleClass().add("settings-footer");
        footer.setAlignment(Pos.CENTER_LEFT);
        BorderPane layout = new BorderPane(scroll);
        layout.setBottom(footer);
        getChildren().addAll(layout, QuestBookView.exitButton("Exit settings", close));
        load(settings.enabled());
        show(Section.MAP);
    }

    VBox navigation() {
        return navigation;
    }

    private static Label label(String text, String style) {
        Label label = new Label(text);
        label.getStyleClass().add(style);
        label.setWrapText(true);
        return label;
    }

    /** Reuse the same controls so changing sections preserves an unsaved draft. */
    private void show(Section section) {
        tabs.forEach(
                (key, tab) -> {
                    tab.getStyleClass().remove("profile-primary");
                    if (key == section) tab.getStyleClass().add("profile-primary");
                });
        VBox heading =
                new VBox(
                        6,
                        label(section.title, "profile-title"),
                        label(section.help, "settings-help"));
        heading.setPadding(new Insets(0, 38, 8, 0));
        body.getChildren().setAll(heading);
        switch (section) {
            case MAP -> {
                row(
                        Option.LEGEND,
                        "Quest color legend",
                        "Show the color key and guide in the lower-left corner.");
                row(
                        Option.QUEST_NAMES,
                        "Quest names on hover",
                        "Show a quest’s name when the pointer moves over it.");
            }
            case CONTROLS -> {
                row(
                        Option.WHEEL_ZOOM,
                        "Scroll to zoom",
                        "Zoom around the pointer. The zoom menu always works.");
                row(
                        Option.REVERSE_ZOOM,
                        "Reverse zoom direction",
                        "Scroll down to zoom in and up to zoom out.");
            }
            case EDITING -> {
                row(
                        Option.EDIT_ONLY_DRAG,
                        "Drag only in edit mode",
                        "Keep quests and entire questlines in place while you play.");
                row(
                        Option.CONFIRM_FORMAT,
                        "Confirm auto-format",
                        "Ask before rearranging the questlines on a page.");
            }
            case SHORTCUTS -> {
                String key = System.getProperty("os.name", "").startsWith("Mac") ? "⌘" : "Ctrl";
                shortcut("Pan the map", "Right-drag");
                shortcut("Select multiple quests", "Left-drag on empty space");
                shortcut("Copy and paste", key + " + C  /  " + key + " + V");
                shortcut("Undo in edit mode", key + " + Z");
                shortcut("Redo in edit mode", key + " + Shift + Z");
                shortcut("Clear selection or close settings", "Esc");
            }
        }
        scroll.setVvalue(0);
    }

    private void row(Option option, String title, String help) {
        CheckBox toggle = switches.get(option);
        toggle.setAccessibleText(title);
        VBox text = new VBox(5, label(title, "profile-label"), label(help, "settings-help"));
        text.setMinWidth(0);
        HBox.setHgrow(text, Priority.ALWAYS);
        HBox card = new HBox(20, text, toggle);
        card.setAlignment(Pos.CENTER_LEFT);
        card.getStyleClass().addAll("profile-card", "settings-row", "clickable");
        text.opacityProperty()
                .bind(
                        javafx.beans.binding.Bindings.when(toggle.disabledProperty())
                                .then(0.55)
                                .otherwise(1.0));
        card.setOnMouseClicked(
                event -> {
                    if (event.isStillSincePress()
                            && event.getButton() == javafx.scene.input.MouseButton.PRIMARY
                            && !toggle.contains(
                                    toggle.sceneToLocal(event.getSceneX(), event.getSceneY())))
                        toggle.fire();
                });
        body.getChildren().add(card);
    }

    private void shortcut(String title, String keys) {
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox row =
                new HBox(10, label(title, "profile-label"), spacer, label(keys, "shortcut-keys"));
        row.getStyleClass().add("profile-card");
        row.setAlignment(Pos.CENTER_LEFT);
        body.getChildren().add(row);
    }

    private void load(Set<Option> values) {
        switches.forEach((key, toggle) -> toggle.setSelected(values.contains(key)));
        updateFooter();
    }

    private Set<Option> draft() {
        var values = EnumSet.noneOf(Option.class);
        switches.forEach(
                (key, toggle) -> {
                    if (toggle.isSelected()) values.add(key);
                });
        return values;
    }

    private void updateFooter() {
        var values = draft();
        reset.setDisable(values.equals(DesktopSettings.defaults()));
        save.setDisable(values.equals(settings.enabled()));
        status.setText(save.isDisabled() ? "This device" : "Unsaved changes");
    }

    private void save() {
        try {
            settings.save(draft());
            apply.run();
            updateFooter();
            status.setText("Settings saved");
        } catch (IOException error) {
            status.setText("Save failed. Try again.");
        }
    }
}
