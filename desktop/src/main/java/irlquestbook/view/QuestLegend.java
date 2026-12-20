package irlquestbook.view;

import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;

import org.kordamp.ikonli.feather.Feather;
import org.kordamp.ikonli.javafx.FontIcon;

/** Fixed map key. Swatches share their fill rules with the live markers. */
final class QuestLegend extends VBox {
    QuestLegend() {
        super(5);
        getStyleClass().add("quest-legend");
        Label title = new Label("Quest colors");
        title.getStyleClass().add("legend-title");
        Region gap = new Region();
        HBox.setHgrow(gap, Priority.ALWAYS);
        Button info = new Button("", new FontIcon(Feather.INFO));
        info.setAccessibleText("Quest guide");
        info.getStyleClass().addAll("legend-info", "clickable");
        Tooltip hint = new Tooltip("Quest guide");
        hint.getStyleClass().add("quest-tooltip");
        info.setTooltip(hint);
        info.setOnAction(event -> showGuide());
        HBox header = new HBox(8, title, gap, info);
        header.setAlignment(Pos.CENTER_LEFT);
        getChildren()
                .addAll(
                        header,
                        key("locked", "Locked"),
                        key("available", "Available"),
                        key("completed", "Rewards ready"),
                        key("claimed", "Finished"));
    }

    private Label key(String state, String text) {
        Region swatch = new Region();
        swatch.getStyleClass().addAll("legend-swatch", state);
        swatch.setMinSize(12, 12);
        swatch.setPrefSize(12, 12);
        swatch.setMaxSize(12, 12);
        Label label = new Label(text, swatch);
        label.setGraphicTextGap(8);
        return label;
    }

    private void showGuide() {
        Alert guide = new Alert(Alert.AlertType.NONE, "", ButtonType.CLOSE);
        guide.initOwner(getScene().getWindow());
        guide.setTitle("Quest guide");
        guide.setHeaderText("Using your quest map");
        guide.setContentText(
                """
Start with a red quest. Click it to check off tasks or choose Complete quest. Finish its prerequisites to unlock a gray quest.

Light blue means rewards are ready. Claim them to turn the quest green. You can undo completion until you claim a reward.

Right-drag to pan. Choose a zoom percentage or enable scroll zoom in Settings. Home resets the camera.

Left-drag empty space to select quests. Drag a quest to move the group or a connector to move a whole chain. If dragging is locked, enter edit mode. Press Delete to remove a selection or Escape to deselect.

Use the pencil to edit. Choose + and click empty space to add a quest. With Connect, click the prerequisite first, then the quest it unlocks.

Hover over a quest or connector and press Ctrl+C to copy the quest or chain. Point to a destination and press Ctrl+V to paste. On Mac, use Command instead of Ctrl.\
""");
        guide.getDialogPane().setPrefWidth(465);
        guide.showAndWait();
    }
}
