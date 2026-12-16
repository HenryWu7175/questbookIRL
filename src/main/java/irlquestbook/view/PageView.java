package irlquestbook.view;

import irlquestbook.model.*;

import javafx.beans.binding.Bindings;
import javafx.beans.value.ChangeListener;
import javafx.collections.ListChangeListener;
import javafx.geometry.Point2D;
import javafx.scene.Cursor;
import javafx.scene.Group;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.shape.Line;
import javafx.scene.shape.Rectangle;
import javafx.scene.transform.Scale;

import org.kordamp.ikonli.feather.Feather;
import org.kordamp.ikonli.javafx.FontIcon;

import java.util.*;
import java.util.function.Consumer;

/** Projects a page onto a canvas. The model owns edges and the view owns selection highlights. */
final class PageView extends Pane {
    private record Edge(Quest source, Quest dest) {}

    private final Page page;
    private final QuestBook book;
    private final Consumer<Quest> open;
    private final Group content = new Group();
    private final Scale zoom = new Scale();
    private final HBox controls = new HBox(8);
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
        content.getTransforms().add(zoom);
        getChildren().add(content);
        tooltip.getStyleClass().add("quest-tooltip");
        tooltip.setMouseTransparent(true);
        tooltip.setVisible(false);
        tooltip.setManaged(false);
        controls.setManaged(false);
        controls.getChildren()
                .addAll(
                        mapButton("Focus nearest questline", Feather.CROSSHAIR, this::focusNearest),
                        mapButton(
                                "Auto-format all questlines on this page",
                                Feather.GRID,
                                this::formatPage));
        getChildren().addAll(tooltip, controls);
        installPanGestures();
        // All endpoints must exist before drawing the first edge of a restored graph.
        page.getQuests().forEach(this::addNode);
        page.getQuests()
                .forEach(dest -> dest.getPrereqs().forEach(source -> connect(source, dest)));
        page.getQuests().addListener(changes);
        book.toolProperty().addListener(toolListener);
    }

    /** Keep the controls and tooltip readable at every map scale. */
    @Override
    protected void layoutChildren() {
        super.layoutChildren();
        controls.autosize();
        controls.relocate(
                getWidth() - controls.getWidth() - 12, getHeight() - controls.getHeight() - 12);
    }

    private Button mapButton(String label, Feather icon, Runnable action) {
        FontIcon graphic = new FontIcon(icon);
        graphic.setIconSize(22);
        Button button = new Button("", graphic);
        button.setAccessibleText(label);
        button.setTooltip(new Tooltip(label));
        button.getStyleClass().addAll("edit-toggle", "clickable");
        button.setPrefSize(40, 40);
        button.disableProperty().bind(Bindings.isEmpty(page.getQuests()));
        button.setOnAction(event -> action.run());
        return button;
    }

    private void focusNearest() {
        Point2D center = content.parentToLocal(getWidth() / 2, getHeight() / 2);
        frame(new QuestlineLayout(page).nearest(center));
    }

    /** Only formatting changes saved coordinates. Show the complete result immediately. */
    private void formatPage() {
        cancelConnection();
        new QuestlineLayout(page).format();
        frame(page.getQuests());
    }

    /** Center the requested markers with room for the toolbar and bottom controls. */
    private void frame(List<Quest> quests) {
        if (quests.isEmpty()) return;
        DoubleSummaryStatistics xs = quests.stream().mapToDouble(Quest::getX).summaryStatistics();
        DoubleSummaryStatistics ys = quests.stream().mapToDouble(Quest::getY).summaryStatistics();
        double width = xs.getMax() - xs.getMin() + QuestView.SIZE;
        double height = ys.getMax() - ys.getMin() + QuestView.SIZE;
        double scale =
                Math.min(
                        1,
                        Math.min(
                                Math.max(1, getWidth() - 80) / width,
                                Math.max(1, getHeight() - 144) / height));
        zoom.setX(scale);
        zoom.setY(scale);
        content.setTranslateX(getWidth() / 2 - (xs.getMin() + width / 2) * scale);
        content.setTranslateY(getHeight() / 2 - (ys.getMin() + height / 2) * scale);
        tooltip.setVisible(false);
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
        double marker = QuestView.SIZE * zoom.getX();
        return content.parentToLocal(
                Math.max(0, Math.min(x, getWidth() - marker)),
                Math.max(0, Math.min(y, getHeight() - marker)));
    }

    /** Return to the page origin without modifying any quest positions. */
    void resetPan() {
        zoom.setX(1);
        zoom.setY(1);
        content.setTranslateX(0);
        content.setTranslateY(0);
    }

    /** Ignore extractor updates caused by state changes. Only structural changes affect lines. */
    private void addNode(Quest q) {
        QuestView node = new QuestView(q, book, this, tooltip, () -> click(q));
        node.setOnContextMenuRequested(
                event -> {
                    tooltip.setVisible(false);
                    cancelConnection();
                    QuestMenu menu = new QuestMenu(q, book.getProfile(), () -> open.accept(q));
                    menu.show(node, event.getScreenX(), event.getScreenY());
                    event.consume();
                });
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
                    if (e.getButton() == MouseButton.PRIMARY && book.getTool() == Tool.DELETE)
                        page.disconnect(source, dest);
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
