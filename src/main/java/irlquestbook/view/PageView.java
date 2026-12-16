package irlquestbook.view;

import irlquestbook.model.*;

import javafx.beans.value.ChangeListener;
import javafx.collections.ListChangeListener;
import javafx.geometry.Point2D;
import javafx.scene.Cursor;
import javafx.scene.Group;
import javafx.scene.control.Label;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.Pane;
import javafx.scene.shape.Line;
import javafx.scene.shape.Rectangle;

import java.util.*;
import java.util.function.Consumer;

/** Projects a page onto a canvas. The model owns edges and the view owns selection highlights. */
final class PageView extends Pane {
    private record Edge(Quest source, Quest dest) {}

    private final Page page;
    private final QuestBook book;
    private final Consumer<Quest> open;
    private final Group content = new Group();
    private Point2D press;
    private Point2D initialOffset;
    private boolean panning;
    private final Label tooltip = new Label();
    private final Map<Quest, QuestView> nodes = new HashMap<>();
    private final Map<Edge, Line> lines = new HashMap<>();
    private final Map<Quest, ListChangeListener<Quest>> edgeListeners = new HashMap<>();
    private Quest pending;
    private final ChangeListener<Tool> toolListener = (obs, old, value) -> cancelConnection();
    private final ListChangeListener<Quest> changes =
            change -> {
                while (change.next()) {
                    change.getRemoved().forEach(this::removeNode);
                    change.getAddedSubList().forEach(this::addNode);
                }
            };

    PageView(Page page, QuestBook book, Consumer<Quest> open) {
        this.page = page;
        this.book = book;
        this.open = open;
        getStyleClass().add("page");
        Rectangle viewport = new Rectangle();
        viewport.widthProperty().bind(widthProperty());
        viewport.heightProperty().bind(heightProperty());
        setClip(viewport);
        // The map can extend beyond the viewport without changing the surrounding layout.
        content.setManaged(false);
        content.setPickOnBounds(false);
        getChildren().add(content);
        tooltip.getStyleClass().add("quest-tooltip");
        tooltip.setMouseTransparent(true);
        tooltip.setVisible(false);
        content.getChildren().add(tooltip);
        installPanGestures();
        // All endpoints must exist before drawing the first edge of a restored graph.
        page.getQuests().forEach(this::addNode);
        page.getQuests()
                .forEach(dest -> dest.getPrereqs().forEach(source -> connect(source, dest)));
        page.getQuests().addListener(changes);
        book.toolProperty().addListener(toolListener);
    }

    /** Dragging empty space moves the camera. A short click still belongs to the create tool. */
    private void installPanGestures() {
        setOnMousePressed(
                e -> {
                    if (e.getTarget() != this || e.getButton() != MouseButton.PRIMARY) return;
                    press = new Point2D(e.getX(), e.getY());
                    initialOffset = new Point2D(content.getTranslateX(), content.getTranslateY());
                    panning = false;
                    requestFocus();
                });
        setOnMouseDragged(
                e -> {
                    if (press == null) return;
                    Point2D delta = new Point2D(e.getX(), e.getY()).subtract(press);
                    if (!panning && delta.magnitude() < QuestView.THRESHOLD) return;
                    panning = true;
                    setCursor(Cursor.CLOSED_HAND);
                    tooltip.setVisible(false);
                    content.setTranslateX(initialOffset.getX() + delta.getX());
                    content.setTranslateY(initialOffset.getY() + delta.getY());
                });
        setOnMouseReleased(
                e -> {
                    if (press == null || e.getButton() != MouseButton.PRIMARY) return;
                    boolean click =
                            !panning && press.distance(e.getX(), e.getY()) < QuestView.THRESHOLD;
                    press = null;
                    setCursor(null);
                    if (click && book.getEditMode() && book.getTool() == Tool.CREATE) {
                        Point2D location = boundedPosition(e.getX(), e.getY());
                        page.createQuest(location.getX(), location.getY());
                    }
                });
    }

    /** Clamp in viewport space, then convert to the map coordinates stored in the save. */
    Point2D boundedPosition(double x, double y) {
        return content.parentToLocal(
                QuestView.bound(x, getWidth()), QuestView.bound(y, getHeight()));
    }

    /** Return to the page origin without modifying any quest positions. */
    void resetPan() {
        content.setTranslateX(0);
        content.setTranslateY(0);
    }

    /** Ignore extractor updates caused by state changes. Only structural changes affect lines. */
    private void addNode(Quest q) {
        QuestView node = new QuestView(q, book, this, tooltip, () -> click(q));
        nodes.put(q, node);
        content.getChildren().add(node);
        ListChangeListener<Quest> listener =
                change -> {
                    while (change.next()) {
                        if (change.wasUpdated() || change.wasPermutated()) continue;
                        change.getRemoved()
                                .forEach(
                                        source ->
                                                content.getChildren()
                                                        .remove(lines.remove(new Edge(source, q))));
                        change.getAddedSubList().forEach(source -> connect(source, q));
                    }
                };
        edgeListeners.put(q, listener);
        q.getPrereqs().addListener(listener);
    }

    private void removeNode(Quest q) {
        if (pending == q) cancelConnection();
        q.getPrereqs().removeListener(edgeListeners.remove(q));
        QuestView node = nodes.remove(q);
        node.dispose();
        content.getChildren().remove(node);
        tooltip.setVisible(false);
    }

    /** Keep endpoints centered when the user drags either quest. */
    private void connect(Quest source, Quest dest) {
        QuestView from = nodes.get(source), to = nodes.get(dest);
        Line line = new Line();
        line.setStrokeWidth(3);
        line.startXProperty().bind(from.layoutXProperty().add(from.widthProperty().divide(2)));
        line.startYProperty().bind(from.layoutYProperty().add(from.heightProperty().divide(2)));
        line.endXProperty().bind(to.layoutXProperty().add(to.widthProperty().divide(2)));
        line.endYProperty().bind(to.layoutYProperty().add(to.heightProperty().divide(2)));
        line.setOnMouseClicked(
                e -> {
                    if (book.getTool() == Tool.DELETE) page.disconnect(source, dest);
                });
        lines.put(new Edge(source, dest), line);
        content.getChildren().add(0, line);
    }

    private void click(Quest q) {
        switch (book.getTool()) {
            case NORMAL -> open.accept(q);
            case CREATE -> {} // Empty canvas clicks create nodes.
            case DELETE -> page.removeQuest(q);
            case CONNECT -> {
                if (pending == null) {
                    pending = q;
                    nodes.get(q).getStyleClass().add("connect-pending");
                } else {
                    page.connect(pending, q);
                    cancelConnection();
                }
            }
        }
    }

    /** Clear both the selection and its visual marker before a page or tool change. */
    void cancelConnection() {
        if (pending != null) {
            nodes.get(pending).getStyleClass().remove("connect-pending");
            pending = null;
        }
    }

    /**
     * The shared tool property outlives removed pages, so detach its strong listener explicitly.
     */
    void dispose() {
        book.toolProperty().removeListener(toolListener);
        page.getQuests().removeListener(changes);
        List.copyOf(nodes.keySet()).forEach(this::removeNode);
        content.getChildren().clear();
        lines.clear();
    }
}
