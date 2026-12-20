package irlquestbook.view;

import irlquestbook.model.*;

import javafx.scene.control.Button;
import javafx.scene.control.Toggle;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.util.Duration;

import org.kordamp.ikonli.Ikon;
import org.kordamp.ikonli.feather.Feather;
import org.kordamp.ikonli.javafx.FontIcon;

import java.util.function.Consumer;

/** Synchronizes the selected canvas tool with the book, including resets when editing ends. */
public class ToolbarView extends HBox {
    private final ToggleGroup group = new ToggleGroup();

    ToolbarView(QuestBook qb, Consumer<Boolean> replay) {
        ToggleButton normal = makeToolButton(Tool.NORMAL, Feather.MOUSE_POINTER);
        ToggleButton create = makeToolButton(Tool.CREATE, Feather.PLUS_SQUARE);
        ToggleButton delete = makeToolButton(Tool.DELETE, Feather.TRASH_2);
        ToggleButton connect = makeToolButton(Tool.CONNECT, Feather.GIT_BRANCH);

        getChildren().addAll(normal, create, delete, connect);
        if (replay != null) {
            boolean mac = System.getProperty("os.name").startsWith("Mac");
            Button undo =
                    historyButton(
                            "Undo",
                            mac ? "Command+Z" : "Ctrl+Z",
                            Feather.CORNER_UP_LEFT,
                            () -> replay.accept(false));
            Button redo =
                    historyButton(
                            "Redo",
                            mac ? "Command+Shift+Z" : "Ctrl+Y / Ctrl+Shift+Z",
                            Feather.CORNER_UP_RIGHT,
                            () -> replay.accept(true));
            undo.disableProperty().bind(qb.history().canUndoProperty().not());
            redo.disableProperty().bind(qb.history().canRedoProperty().not());
            HBox.setMargin(undo, new javafx.geometry.Insets(0, 0, 0, 8));
            getChildren().addAll(undo, redo);
        }

        normal.setSelected(true);

        group.selectedToggleProperty()
                .addListener(
                        (obs, old, sel) -> {
                            if (sel != null) qb.setTool((Tool) sel.getUserData());
                            else group.selectToggle(old);
                        });

        qb.toolProperty()
                .addListener(
                        (obs, old, val) -> {
                            for (Toggle t : group.getToggles()) {
                                if (t.getUserData() == val) {
                                    group.selectToggle(t);
                                    break;
                                }
                            }
                        });
    }

    private Button historyButton(String label, String shortcut, Ikon icon, Runnable action) {
        FontIcon graphic = new FontIcon(icon);
        graphic.setIconSize(22);
        Button button = new Button("", graphic);
        button.setAccessibleText(label);
        button.getStyleClass().addAll("clickable", "edit-toggle");
        button.setPrefSize(40, 40);
        Tooltip hint = new Tooltip(label + " (" + shortcut + ")");
        hint.getStyleClass().add("quest-tooltip");
        hint.setShowDelay(Duration.millis(250));
        button.setTooltip(hint);
        button.setOnAction(e -> action.run());
        return button;
    }

    private ToggleButton makeToolButton(Tool tool, Ikon ikon) {
        FontIcon icon = new FontIcon(ikon);
        icon.setIconSize(24);

        ToggleButton btn = new ToggleButton();
        btn.setGraphic(icon);
        btn.getStyleClass().addAll("clickable", "edit-toggle");
        btn.setUserData(tool);
        btn.setAccessibleText(tool.name());
        btn.setTooltip(new javafx.scene.control.Tooltip(tool.name()));
        btn.setPrefSize(40, 40);
        btn.setToggleGroup(group);

        return btn;
    }
}
