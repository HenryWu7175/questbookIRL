package irlquestbook.view;

import irlquestbook.model.*;
import irlquestbook.service.PageTemplate;

import javafx.animation.PauseTransition;
import javafx.beans.binding.Bindings;
import javafx.beans.value.ChangeListener;
import javafx.collections.ListChangeListener;
import javafx.css.PseudoClass;
import javafx.geometry.Point2D;
import javafx.scene.Cursor;
import javafx.scene.Group;
import javafx.scene.control.Button;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Tooltip;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.paint.Color;
import javafx.scene.shape.Line;
import javafx.scene.shape.Rectangle;
import javafx.scene.transform.Scale;
import javafx.util.Duration;

import org.kordamp.ikonli.feather.Feather;
import org.kordamp.ikonli.javafx.FontIcon;

import java.util.*;
import java.util.function.Consumer;

/** Projects a page onto a canvas. The model owns edges and the view owns selection highlights. */
final class PageView extends Pane {
    private record Edge(Quest source, Quest dest) {}

    /** Share endpoints so the wider pointer target follows the visible stroke at every zoom. */
    private static final class Connector extends Group {
        private final Line stroke = new Line();
        private final Line target = new Line();

        Connector(QuestView from, QuestView to, Scale zoom) {
            stroke.getStyleClass().add("quest-connector");
            stroke.setMouseTransparent(true);
            stroke.strokeWidthProperty().bind(Bindings.divide(4.0, zoom.xProperty()));
            stroke.startXProperty()
                    .bind(from.layoutXProperty().add(from.widthProperty().divide(2)));
            stroke.startYProperty()
                    .bind(from.layoutYProperty().add(from.heightProperty().divide(2)));
            stroke.endXProperty().bind(to.layoutXProperty().add(to.widthProperty().divide(2)));
            stroke.endYProperty().bind(to.layoutYProperty().add(to.heightProperty().divide(2)));

            target.getStyleClass().add("connector-target");
            target.setStroke(Color.TRANSPARENT);
            target.strokeWidthProperty().bind(Bindings.divide(12.0, zoom.xProperty()));
            target.startXProperty().bind(stroke.startXProperty());
            target.startYProperty().bind(stroke.startYProperty());
            target.endXProperty().bind(stroke.endXProperty());
            target.endYProperty().bind(stroke.endYProperty());
            getChildren().addAll(stroke, target);
        }
    }

    private static final PseudoClass HIGHLIGHT = PseudoClass.getPseudoClass("highlighted");
    private final Map<Quest, Point2D> dragOrigins = new HashMap<>();
    private List<Quest> highlighted = List.of();
    private Point2D linePress;
    private boolean lineMoved;

    private final Page page;
    private final QuestBook book;
    private final Consumer<Quest> open;
    private final Group content = new Group();
    private final Scale zoom = new Scale();
    private final HBox controls = new HBox(8);
    private final QuestLegend legend = new QuestLegend();
    private Quest hovered;
    private Point2D pointer;
    private Point2D previousPaste;
    private int repeats;
    private final Label notice = new Label();
    private final PauseTransition hideNotice = new PauseTransition(Duration.seconds(1.6));

    record Copy(PageTemplate template, Point2D anchor, int size) {}

    private Point2D press;
    private Point2D initialOffset;
    private boolean panning;
    private final Label tooltip = new Label();
    private final Map<Quest, QuestView> nodes = new HashMap<>();
    private final Map<Edge, Connector> lines = new HashMap<>();
    private final Map<Quest, ListChangeListener<Quest>> edgeListeners = new HashMap<>();
    private Quest pending;
    private ContextMenu activeMenu;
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
                        mapButton(
                                "Focus nearest questline",
                                "Auto-position camera\nCenter and fit the nearest questline.",
                                Feather.CROSSHAIR,
                                this::focusNearest),
                        mapButton(
                                "Auto-format all questlines on this page",
                                "Auto-format page\n"
                                        + "Rearrange and save quest positions without moving the"
                                        + " camera.",
                                Feather.GRID,
                                this::formatPage));
        legend.setManaged(false);
        notice.setMouseTransparent(true);
        notice.setManaged(false);
        notice.setVisible(false);
        notice.getStyleClass().add("quest-tooltip");
        hideNotice.setOnFinished(e -> notice.setVisible(false));
        getChildren().addAll(tooltip, controls, legend, notice);
        addEventFilter(MouseEvent.MOUSE_MOVED, e -> pointer = new Point2D(e.getX(), e.getY()));
        setOnMouseExited(e -> pointer = null);
        installPanGestures();
        addEventFilter(
                MouseEvent.MOUSE_PRESSED,
                event -> {
                    if (activeMenu == null) return;
                    dismissMenu();
                    // A dismissal click must not also create a quest under the popup.
                    if (event.getTarget() == this && event.getButton() == MouseButton.PRIMARY) {
                        event.consume();
                    }
                });
        sceneProperty()
                .addListener(
                        (obs, old, scene) -> {
                            if (scene == null) dismissMenu();
                        });
        setOnContextMenuRequested(
                event -> {
                    if (event.getTarget() != this) return;
                    showMenu(canvasMenu(), event.getScreenX(), event.getScreenY());
                    event.consume();
                });
        // All endpoints must exist before drawing the first edge of a restored graph.
        page.getQuests().forEach(this::addNode);
        page.getQuests()
                .forEach(dest -> dest.getPrereqs().forEach(source -> connect(source, dest)));
        page.getQuests().addListener(changes);
        book.toolProperty().addListener(toolListener);
    }

    /** Copy the current hover selection, independently of future edits or page changes. */
    Optional<Copy> copySelection() {
        List<Quest> selected = hovered == null ? highlighted : List.of(hovered);
        if (selected.isEmpty()) {
            notifyUser("Hover over a quest or connector to copy");
            return Optional.empty();
        }
        Quest first = selected.getFirst();
        Point2D anchor =
                selected.size() == 1 || pointer == null
                        ? new Point2D(
                                first.getX() + QuestView.SIZE / 2,
                                first.getY() + QuestView.SIZE / 2)
                        : content.parentToLocal(pointer);
        previousPaste = null;
        notifyUser(
                selected.size() == 1
                        ? "Quest copied"
                        : "Questline copied (" + selected.size() + " quests)");
        return Optional.of(
                new Copy(PageTemplate.copy(page.getName(), selected), anchor, selected.size()));
    }

    /**
     * Paste under the pointer, or in the center when the pointer is over the sidebar. Offset
     * consecutive copies so they remain individually selectable.
     */
    void paste(Copy copy) {
        if (copy == null) {
            notifyUser("Copy a quest or connector first");
            return;
        }
        if (!hasRoom(copy.size())) return;
        Point2D destination =
                content.parentToLocal(
                        pointer == null ? new Point2D(getWidth() / 2, getHeight() / 2) : pointer);
        boolean overSelection = hovered != null || !highlighted.isEmpty();
        repeats = destination.equals(previousPaste) ? repeats + 1 : overSelection ? 1 : 0;
        previousPaste = destination;
        Point2D delta = destination.subtract(copy.anchor()).add(0, repeats * (QuestView.SIZE + 14));
        cancelConnection();
        try {
            copy.template().paste(page, delta.getX(), delta.getY());
        } catch (IllegalArgumentException invalid) {
            notifyUser(invalid.getMessage());
            return;
        }
        notifyUser(copy.size() == 1 ? "Quest pasted" : "Questline pasted");
    }

    private boolean hasRoom(int count) {
        if (page.canAdd(count)) return true;
        notifyUser("Each page can hold up to " + Page.MAX_QUESTS + " quests");
        return false;
    }

    private void notifyUser(String message) {
        notice.setText(message);
        notice.setVisible(true);
        notice.applyCss();
        notice.autosize();
        notice.relocate((getWidth() - notice.getWidth()) / 2, 68);
        hideNotice.playFromStart();
    }

    /** The canvas and all markers share a single right-click popup at a time. */
    private void showMenu(ContextMenu menu, double x, double y) {
        dismissMenu();
        cancelConnection();
        tooltip.setVisible(false);
        activeMenu = menu;
        menu.setOnHidden(
                event -> {
                    if (activeMenu == menu) activeMenu = null;
                });
        menu.show(this, x, y);
    }

    private void dismissMenu() {
        if (activeMenu != null) activeMenu.hide();
    }

    /** Offer a mode switch only on empty space. Markers have their own context menu. */
    ContextMenu canvasMenu() {
        boolean editing = book.getEditMode();
        MenuItem toggle = new MenuItem(editing ? "Exit edit mode" : "Enter edit mode");
        toggle.setOnAction(event -> book.setEditMode(!editing));
        MenuItem export = new MenuItem("Save page template...");
        export.setOnAction(event -> PageFiles.exportPage(getScene().getWindow(), page));
        return new ContextMenu(toggle, export);
    }

    /** Keep the controls and tooltip readable at every map scale. */
    @Override
    protected void layoutChildren() {
        super.layoutChildren();
        controls.autosize();
        legend.autosize();
        legend.relocate(12, getHeight() - legend.getHeight() - 12);
        controls.relocate(
                getWidth() - controls.getWidth() - 12, getHeight() - controls.getHeight() - 12);
    }

    private Button mapButton(String label, String help, Feather icon, Runnable action) {
        FontIcon graphic = new FontIcon(icon);
        graphic.setIconSize(22);
        Button button = new Button("", graphic);
        button.setAccessibleText(label);
        Tooltip hint = new Tooltip(help);
        hint.getStyleClass().add("quest-tooltip");
        hint.setShowDelay(Duration.millis(250));
        button.setTooltip(hint);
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

    /** Rearrange the quests without changing the user's current pan or zoom. */
    private void formatPage() {
        cancelConnection();
        new QuestlineLayout(page).format();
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
                    if (click
                            && book.getEditMode()
                            && book.getTool() == Tool.CREATE
                            && hasRoom(1)) {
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
        node.addEventHandler(MouseEvent.MOUSE_ENTERED, event -> hovered = q);
        node.addEventHandler(
                MouseEvent.MOUSE_EXITED,
                event -> {
                    if (hovered == q) hovered = null;
                });
        node.setOnContextMenuRequested(
                event -> {
                    QuestMenu menu = new QuestMenu(q, book.getProfile(), () -> open.accept(q));
                    showMenu(menu, event.getScreenX(), event.getScreenY());
                    event.consume();
                });
        nodes.put(q, node);
        content.getChildren().add(node);
        ListChangeListener<Quest> listener =
                change -> {
                    while (change.next()) {
                        if (change.wasUpdated() || change.wasPermutated()) continue;
                        clearLineGesture();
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
        if (hovered == q) hovered = null;
        clearLineGesture();
        if (pending == q) cancelConnection();
        q.getPrereqs().removeListener(edgeListeners.remove(q));
        QuestView node = nodes.remove(q);
        node.dispose();
        content.getChildren().remove(node);
        tooltip.setVisible(false);
    }

    /** Keep endpoints centered when the user drags either quest. */
    private void connect(Quest source, Quest dest) {
        Connector connector = new Connector(nodes.get(source), nodes.get(dest), zoom);
        Line line = connector.target;
        line.setCursor(Cursor.OPEN_HAND);
        line.setOnMouseEntered(
                e -> {
                    if (linePress == null) highlightLine(source);
                });
        line.setOnMouseExited(
                e -> {
                    if (linePress == null) clearLineGesture();
                });
        line.setOnMousePressed(
                e -> {
                    if (e.getButton() != MouseButton.PRIMARY) return;
                    if (highlighted.isEmpty()) highlightLine(source);
                    linePress = new Point2D(e.getSceneX(), e.getSceneY());
                    for (Quest q : highlighted) dragOrigins.put(q, new Point2D(q.getX(), q.getY()));
                    line.setCursor(Cursor.CLOSED_HAND);
                    e.consume();
                });
        line.setOnMouseDragged(this::dragQuestline);
        line.setOnMouseReleased(
                e -> {
                    if (linePress == null || e.getButton() != MouseButton.PRIMARY) return;
                    boolean click =
                            !lineMoved
                                    && linePress.distance(e.getSceneX(), e.getSceneY())
                                            < QuestView.THRESHOLD;
                    line.setCursor(Cursor.OPEN_HAND);
                    linePress = null;
                    lineMoved = false;
                    dragOrigins.clear();
                    if (!line.isHover()) clearLineGesture();
                    if (click && book.getTool() == Tool.DELETE) page.disconnect(source, dest);
                    e.consume();
                });
        lines.put(new Edge(source, dest), connector);
        content.getChildren().add(0, connector);
    }

    private void highlightLine(Quest source) {
        clearLineGesture();
        highlighted = new QuestlineLayout(page).connectedTo(source);
        setLineEmphasis(true);
    }

    /** Each edge is visited once through its destination, including edges at forks and merges. */
    private void setLineEmphasis(boolean active) {
        for (Quest q : highlighted) {
            nodes.get(q).highlightQuestline(active);
            for (Quest parent : q.getPrereqs()) {
                Connector connector = lines.get(new Edge(parent, q));
                if (connector != null) connector.stroke.pseudoClassStateChanged(HIGHLIGHT, active);
            }
        }
    }

    /**
     * Apply a single map-space delta to the initial positions. Clamping individual markers would
     * distort the questline when a branch extends beyond the viewport.
     */
    private void dragQuestline(MouseEvent event) {
        if (linePress == null) return;
        Point2D delta = new Point2D(event.getSceneX(), event.getSceneY()).subtract(linePress);
        if (!lineMoved && delta.magnitude() < QuestView.THRESHOLD) return;
        lineMoved = true;
        Point2D offset = delta.multiply(1 / zoom.getX());
        dragOrigins.forEach(
                (quest, origin) -> {
                    quest.xProperty().set(origin.getX() + offset.getX());
                    quest.yProperty().set(origin.getY() + offset.getY());
                });
        event.consume();
    }

    private void clearLineGesture() {
        setLineEmphasis(false);
        highlighted = List.of();
        dragOrigins.clear();
        linePress = null;
        lineMoved = false;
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
                    if (q.getPrereqs().size() >= Quest.MAX_PREREQUISITES)
                        notifyUser(
                                "A quest can have up to "
                                        + Quest.MAX_PREREQUISITES
                                        + " prerequisites");
                    else page.connect(pending, q);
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
        hideNotice.stop();
        dismissMenu();
        book.toolProperty().removeListener(toolListener);
        page.getQuests().removeListener(changes);
        List.copyOf(nodes.keySet()).forEach(this::removeNode);
        content.getChildren().clear();
        lines.clear();
    }
}
