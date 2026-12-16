package irlquestbook.view;

import irlquestbook.model.*;

import javafx.beans.value.ChangeListener;
import javafx.css.PseudoClass;
import javafx.geometry.Point2D;
import javafx.scene.control.Label;
import javafx.scene.layout.StackPane;

import java.util.Locale;

/**
 * A quest marker. A primary-button press becomes a drag only after passing the movement threshold.
 */
final class QuestView extends StackPane {
    private static final double SIZE = 30, THRESHOLD = 5;
    private final Quest quest;
    private final ChangeListener<QuestState> listener = (obs, old, state) -> styleState(state);
    private Point2D start;
    private double originX, originY;
    private boolean moved;

    QuestView(Quest quest, QuestBook book, Label tooltip, Runnable click) {
        this.quest = quest;
        setPrefSize(SIZE, SIZE);
        setMinSize(USE_PREF_SIZE, USE_PREF_SIZE);
        setMaxSize(USE_PREF_SIZE, USE_PREF_SIZE);
        getStyleClass().addAll("quest", "clickable");
        quest.stateProperty().addListener(listener);
        styleState(quest.stateProperty().get());
        layoutXProperty().bind(quest.xProperty());
        layoutYProperty().bind(quest.yProperty());
        setOnMousePressed(
                e -> {
                    if (!e.isPrimaryButtonDown()) return;
                    start = new Point2D(e.getSceneX(), e.getSceneY());
                    moved = false;
                    tooltip.setVisible(false);
                    originX = quest.getX();
                    originY = quest.getY();
                });
        setOnMouseDragged(
                e -> {
                    if (start == null) return;
                    Point2D delta = new Point2D(e.getSceneX(), e.getSceneY()).subtract(start);
                    moved |= delta.magnitude() >= THRESHOLD;
                    if (!moved || !book.getEditMode() || book.getTool() != Tool.NORMAL) return;
                    quest.xProperty()
                            .set(
                                    bound(
                                            originX + delta.getX(),
                                            getParent().getLayoutBounds().getWidth()));
                    quest.yProperty()
                            .set(
                                    bound(
                                            originY + delta.getY(),
                                            getParent().getLayoutBounds().getHeight()));
                });
        setOnMouseReleased(
                e -> {
                    if (start == null) return;
                    boolean open =
                            !moved && start.distance(e.getSceneX(), e.getSceneY()) < THRESHOLD;
                    start = null;
                    if (open) click.run();
                });
        setOnMouseEntered(
                e -> {
                    tooltip.setText(quest.getName());
                    tooltip.toFront();
                    tooltip.setVisible(start == null);
                });
        setOnMouseExited(e -> tooltip.setVisible(false));
        setOnMouseMoved(
                e -> {
                    Point2D p = getParent().sceneToLocal(e.getSceneX(), e.getSceneY());
                    tooltip.relocate(p.getX() + 15, p.getY() + 5);
                    tooltip.setVisible(start == null);
                });
    }

    /** Reserve space for the marker even along the bottom and right edges. */
    static double bound(double position, double extent) {
        return Math.max(0, Math.min(position, extent - SIZE));
    }

    private void styleState(QuestState state) {
        for (QuestState value : QuestState.values())
            pseudoClassStateChanged(
                    PseudoClass.getPseudoClass(value.name().toLowerCase(Locale.ROOT)),
                    value == state);
    }

    void dispose() {
        quest.stateProperty().removeListener(listener);
    }
}
