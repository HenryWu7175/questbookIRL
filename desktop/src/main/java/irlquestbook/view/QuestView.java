package irlquestbook.view;

import irlquestbook.model.*;

import javafx.animation.ScaleTransition;
import javafx.beans.value.ChangeListener;
import javafx.css.PseudoClass;
import javafx.geometry.Point2D;
import javafx.scene.control.Label;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.StackPane;
import javafx.util.Duration;

import java.util.Locale;

/**
 * A quest marker. A primary-button press becomes a drag only after passing the movement threshold.
 */
final class QuestView extends StackPane {
    static final double SIZE = 30;
    static final double THRESHOLD = 5;
    private final Quest quest;
    private static final PseudoClass HIGHLIGHT = PseudoClass.getPseudoClass("highlighted");
    private final ScaleTransition emphasis = new ScaleTransition(Duration.millis(120), this);
    private boolean pointerOver;
    private boolean linked;
    private final ChangeListener<QuestState> listener = (obs, old, state) -> styleState(state);
    private Point2D start;
    private Point2D origin;
    private boolean moved;

    QuestView(Quest quest, QuestBook book, PageView viewport, Label tooltip, Runnable click) {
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
                    if (e.getButton() != MouseButton.PRIMARY) return;
                    viewport.beginMarkerDrag(quest);
                    start = new Point2D(e.getSceneX(), e.getSceneY());
                    moved = false;
                    tooltip.setVisible(false);
                    origin = getParent().localToParent(quest.getX(), quest.getY());
                });
        setOnMouseDragged(
                e -> {
                    if (start == null) return;
                    Point2D delta = new Point2D(e.getSceneX(), e.getSceneY()).subtract(start);
                    moved |= delta.magnitude() >= THRESHOLD;
                    if (!moved || book.getTool() != Tool.NORMAL) return;
                    Point2D position =
                            viewport.boundedPosition(
                                    origin.getX() + delta.getX(), origin.getY() + delta.getY());
                    viewport.moveMarker(quest, position);
                });
        setOnMouseReleased(
                e -> {
                    if (start == null || e.getButton() != MouseButton.PRIMARY) return;
                    boolean open =
                            !moved && start.distance(e.getSceneX(), e.getSceneY()) < THRESHOLD;
                    start = null;
                    viewport.finishMove();
                    if (open) click.run();
                });
        setOnMouseEntered(
                e -> {
                    pointerOver = true;
                    updateEmphasis();
                    tooltip.setText(quest.getName());
                    tooltip.autosize();
                    tooltip.toFront();
                    tooltip.setVisible(start == null && viewport.showNames());
                });
        setOnMouseExited(
                e -> {
                    pointerOver = false;
                    updateEmphasis();
                    tooltip.setVisible(false);
                });
        setOnMouseMoved(
                e -> {
                    Point2D p = viewport.sceneToLocal(e.getSceneX(), e.getSceneY());
                    tooltip.relocate(p.getX() + 15, p.getY() + 5);
                    tooltip.setVisible(start == null && viewport.showNames());
                });
    }

    /** A connector drag keeps the whole component highlighted even if the pointer leaves it. */
    void highlightQuestline(boolean active) {
        linked = active;
        updateEmphasis();
    }

    /** Scale around the center so the connector endpoints and stored positions stay fixed. */
    private void updateEmphasis() {
        pseudoClassStateChanged(HIGHLIGHT, pointerOver || linked);
        double scale = pointerOver ? 1.18 : linked ? 1.1 : 1;
        emphasis.stop();
        emphasis.setToX(scale);
        emphasis.setToY(scale);
        emphasis.playFromStart();
    }

    private void styleState(QuestState state) {
        for (QuestState value : QuestState.values())
            pseudoClassStateChanged(
                    PseudoClass.getPseudoClass(value.name().toLowerCase(Locale.ROOT)),
                    value == state);
    }

    void dispose() {
        emphasis.stop();
        quest.stateProperty().removeListener(listener);
    }
}
