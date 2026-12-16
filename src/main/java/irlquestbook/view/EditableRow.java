package irlquestbook.view;

import javafx.beans.property.StringProperty;
import javafx.beans.value.ObservableBooleanValue;
import javafx.scene.control.*;
import javafx.scene.layout.*;

import org.kordamp.ikonli.feather.Feather;
import org.kordamp.ikonli.javafx.FontIcon;

/**
 * Shared checklist presentation. Commands own the transitions so checking XP cannot bypass the
 * award.
 */
final class EditableRow extends HBox {
    // The model keeps a weak listener so closing a panel can release its controls.
    private final javafx.beans.value.ChangeListener<Boolean> sync;

    EditableRow(
            StringProperty name,
            ObservableBooleanValue checked,
            ObservableBooleanValue disabled,
            boolean editing,
            Runnable action,
            Runnable delete) {
        super(10);
        CheckBox box = new CheckBox();
        box.getStyleClass().addAll("checkbox", "clickable");
        sync = (obs, old, value) -> box.setSelected(value);
        box.setSelected(checked.get());
        box.setDisable(editing);
        if (!editing) {
            box.disableProperty().bind(disabled);
            box.setOnAction(
                    e -> {
                        action.run();
                        box.setSelected(checked.get());
                    });
        }
        getChildren().add(box);
        if (editing) {
            TextField field = new TextField();
            field.textProperty().bindBidirectional(name);
            EditorLimits.name(field);
            HBox.setHgrow(field, Priority.ALWAYS);
            Button remove = new Button("", new FontIcon(Feather.TRASH_2));
            remove.setAccessibleText("Delete row");
            remove.setOnAction(
                    e -> {
                        delete.run();
                        ((VBox) getParent()).getChildren().remove(this);
                    });
            getChildren().addAll(field, remove);
        } else {
            Label label = new Label();
            label.textProperty().bind(name);
            label.getStyleClass().addAll("detail", "checkbox-row");
            getChildren().add(label);
            checked.addListener(new javafx.beans.value.WeakChangeListener<>(sync));
        }
    }
}
