package irlquestbook.view;

import irlquestbook.model.*;
import irlquestbook.service.DesktopSettings;
import irlquestbook.service.DesktopSettings.Option;
import irlquestbook.service.PageTemplate;
import irlquestbook.shared.Limits;

import javafx.animation.PauseTransition;
import javafx.beans.binding.Bindings;
import javafx.beans.value.ChangeListener;
import javafx.collections.ListChangeListener;
import javafx.css.PseudoClass;
import javafx.geometry.Point2D;
import javafx.geometry.Side;
import javafx.scene.Cursor;
import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.ContextMenuEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.ScrollEvent;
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
    private final boolean structureOnly;
    private Set<Option> preferences = DesktopSettings.defaults();
    private final Tooltip zoomHint =
            new Tooltip("Page zoom\nChoose a percentage or scroll over the map.");

    /** Update existing canvases without replacing their camera, selection or history. */
    void applySettings(Set<Option> settings) {
        preferences = settings;
        legend.setVisible(settings.contains(Option.LEGEND));
        zoomHint.setText(
                settings.contains(Option.WHEEL_ZOOM)
                        ? "Page zoom\nChoose a percentage or scroll over the map."
                        : "Page zoom\nChoose a percentage. Scroll zoom is off in Settings.");
        if (!showNames()) tooltip.setVisible(false);
    }

    boolean showNames() {
        return preferences.contains(Option.QUEST_NAMES);
    }

    /** Keep the viewport stable when a new cloud revision replaces the graph. */
    void copyCamera(PageView previous) {
        zoom.setX(previous.zoom.getX());
        zoom.setY(previous.zoom.getY());
        content.setTranslateX(previous.content.getTranslateX());
        content.setTranslateY(previous.content.getTranslateY());
    }

    private boolean canMove() {
        return book.getEditMode()
                || (!structureOnly && !preferences.contains(Option.EDIT_ONLY_DRAG));
    }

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
    private Runnable finishMove;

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
    private final Rectangle box = new Rectangle();
    private static final PseudoClass SELECTED = PseudoClass.getPseudoClass("selected");
    private final Set<Quest> selection = new LinkedHashSet<>();
    private Point2D panStart;
    private long pressedAt;
    private boolean suppressPopup;
    private ContextMenuEvent deferredMenu;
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
        this(page, book, open, false);
    }

    /** Owner drafts edit structure without recording local reward or progress actions. */
    PageView(Page page, QuestBook book, Consumer<Quest> open, boolean structureOnly) {
        this.structureOnly = structureOnly;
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
                        zoomMenu(),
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
        if (structureOnly && !book.getEditMode()) controls.getChildren().removeLast();
        legend.setManaged(false);
        notice.setMouseTransparent(true);
        notice.setManaged(false);
        notice.setVisible(false);
        notice.getStyleClass().add("quest-tooltip");
        hideNotice.setOnFinished(e -> notice.setVisible(false));
        box.setManaged(false);
        box.setMouseTransparent(true);
        box.setVisible(false);
        box.getStyleClass().add("selection-box");
        getChildren().addAll(box, tooltip, controls, legend, notice);
        addEventFilter(MouseEvent.MOUSE_MOVED, e -> pointer = new Point2D(e.getX(), e.getY()));
        setOnMouseExited(e -> pointer = null);
        installMapGestures();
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

    /** An explicit box selection takes precedence over a hovered marker or connector. */
    Optional<Copy> copySelection() {
        List<Quest> selected =
                !selection.isEmpty()
                        ? List.copyOf(selection)
                        : hovered == null ? highlighted : List.of(hovered);
        if (selected.isEmpty()) {
            notifyUser("Hover over a quest or connector to copy");
            return Optional.empty();
        }
        Quest first = selected.getFirst();
        Point2D anchor =
                selected.size() == 1 || pointer == null || !selection.isEmpty()
                        ? new Point2D(
                                first.getX() + QuestView.SIZE / 2,
                                first.getY() + QuestView.SIZE / 2)
                        : content.parentToLocal(pointer);
        previousPaste = null;
        notifyUser(selected.size() == 1 ? "Quest copied" : selected.size() + " quests copied");
        return Optional.of(
                new Copy(PageTemplate.copy(page.getName(), selected), anchor, selected.size()));
    }

    /**
     * Paste under the pointer, or in the center when the pointer is over the sidebar. Offset
     * consecutive copies so they remain individually selectable.
     */
    void paste(Copy copy) {
        if (structureOnly && !book.getEditMode()) return;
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
            book.history()
                    .editMap(page, () -> copy.template().paste(page, delta.getX(), delta.getY()));
        } catch (IllegalArgumentException invalid) {
            notifyUser(invalid.getMessage());
            return;
        }
        clearSelection();
        notifyUser(copy.size() == 1 ? "Quest pasted" : copy.size() + " quests pasted");
    }

    private boolean hasRoom(int count) {
        if (page.canAdd(count)) return true;
        notifyUser("Each page can hold up to " + Limits.MAX_QUESTS + " quests");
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
        return structureOnly ? new ContextMenu(export) : new ContextMenu(toggle, export);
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

    private MenuButton zoomMenu() {
        MenuButton menu = new MenuButton();
        menu.setAccessibleText("Page zoom");
        menu.setPopupSide(Side.TOP);
        menu.getStyleClass().addAll("edit-toggle", "clickable", "zoom-menu");
        menu.setPrefSize(78, 40);
        menu.textProperty()
                .bind(
                        Bindings.createStringBinding(
                                () -> Math.round(zoom.getX() * 100) + "%", zoom.xProperty()));
        zoomHint.getStyleClass().add("quest-tooltip");
        zoomHint.setShowDelay(Duration.millis(250));
        menu.setTooltip(zoomHint);
        for (int percent = 50; percent <= 200; percent += 25) {
            double scale = percent / 100.0;
            MenuItem item = new MenuItem(percent + "%");
            item.setOnAction(e -> zoomAt(scale, getWidth() / 2, getHeight() / 2));
            menu.getItems().add(item);
        }
        return menu;
    }

    /** Preserve the map point beneath the mouse or the center of the viewport. */
    private void zoomAt(double scale, double x, double y) {
        Point2D anchor = content.parentToLocal(x, y);
        zoom.setX(scale);
        zoom.setY(scale);
        content.setTranslateX(x - anchor.getX() * scale);
        content.setTranslateY(y - anchor.getY() * scale);
        tooltip.setVisible(false);
    }

    private void focusNearest() {
        Point2D center = content.parentToLocal(getWidth() / 2, getHeight() / 2);
        frame(new QuestlineLayout(page).nearest(center));
    }

    /** Rearrange the quests without changing the user's current pan or zoom. */
    private void formatPage() {
        if (preferences.contains(Option.CONFIRM_FORMAT)) {
            Alert confirm =
                    new Alert(
                            Alert.AlertType.CONFIRMATION,
                            "This will reposition the quests on this page.",
                            ButtonType.CANCEL,
                            ButtonType.OK);
            confirm.initOwner(getScene().getWindow());
            confirm.setHeaderText("Auto-format this page?");
            if (confirm.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) return;
        }
        cancelConnection();
        book.history().editMap(page, () -> new QuestlineLayout(page).format());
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

    /** Restrict map gestures to empty space, markers and connectors, excluding fixed overlays. */
    private boolean onMap(Object target) {
        if (target == this) return true;
        for (Node node = (Node) target; node != null && node != this; node = node.getParent())
            if (node == content) return true;
        return false;
    }

    private void installMapGestures() {
        addEventFilter(
                ScrollEvent.SCROLL,
                e -> {
                    if (!preferences.contains(Option.WHEEL_ZOOM)
                            || !onMap(e.getTarget())
                            || e.getDeltaY() == 0
                            || e.isInertia()) return;
                    if (press == null && panStart == null && linePress == null) {
                        double step = zoom.getX() * 4;
                        boolean zoomIn =
                                (e.getDeltaY() > 0) != preferences.contains(Option.REVERSE_ZOOM);
                        double next = zoomIn ? Math.floor(step) + 1 : Math.ceil(step) - 1;
                        zoomAt(Math.clamp(next / 4, .5, 2), e.getX(), e.getY());
                    }
                    e.consume();
                });
        // Some systems request a context menu on press, others on release.
        addEventFilter(
                ContextMenuEvent.CONTEXT_MENU_REQUESTED,
                e -> {
                    if (!e.isKeyboardTrigger() && onMap(e.getTarget())) {
                        if (panStart != null) {
                            deferredMenu = e.copyFor(e.getSource(), e.getTarget());
                            e.consume();
                        } else if (suppressPopup) e.consume();
                    }
                });
        addEventFilter(
                MouseEvent.MOUSE_PRESSED,
                e -> {
                    if (!onMap(e.getTarget()) || e.getButton() != MouseButton.SECONDARY) return;
                    dismissMenu();
                    requestFocus();
                    panStart = new Point2D(e.getX(), e.getY());
                    initialOffset = new Point2D(content.getTranslateX(), content.getTranslateY());
                    pressedAt = System.nanoTime();
                    suppressPopup = false;
                    deferredMenu = null;
                    tooltip.setVisible(false);
                });
        addEventFilter(
                MouseEvent.MOUSE_DRAGGED,
                e -> {
                    if (panStart == null) return;
                    Point2D delta = new Point2D(e.getX(), e.getY()).subtract(panStart);
                    if (suppressPopup || delta.magnitude() >= QuestView.THRESHOLD) {
                        suppressPopup = true;
                        setCursor(Cursor.CLOSED_HAND);
                        content.setTranslateX(initialOffset.getX() + delta.getX());
                        content.setTranslateY(initialOffset.getY() + delta.getY());
                    }
                    e.consume();
                });
        addEventFilter(
                MouseEvent.MOUSE_RELEASED,
                e -> {
                    if (panStart == null || e.getButton() != MouseButton.SECONDARY) return;
                    suppressPopup |=
                            System.nanoTime() - pressedAt >= 350_000_000L
                                    || panStart.distance(e.getX(), e.getY()) >= QuestView.THRESHOLD;
                    panStart = null;
                    setCursor(null);
                    if (!suppressPopup && deferredMenu != null) {
                        ((Node) deferredMenu.getTarget()).fireEvent(deferredMenu);
                        suppressPopup = true;
                    }
                    deferredMenu = null;
                });
        setOnMousePressed(
                e -> {
                    if (e.getTarget() != this || e.getButton() != MouseButton.PRIMARY) return;
                    clearSelection();
                    press = new Point2D(e.getX(), e.getY());
                    requestFocus();
                });
        setOnMouseDragged(
                e -> {
                    if (press == null
                            || (!box.isVisible()
                                    && press.distance(e.getX(), e.getY()) < QuestView.THRESHOLD))
                        return;
                    box.setVisible(true);
                    box.setX(Math.min(press.getX(), e.getX()));
                    box.setY(Math.min(press.getY(), e.getY()));
                    box.setWidth(Math.abs(press.getX() - e.getX()));
                    box.setHeight(Math.abs(press.getY() - e.getY()));
                    nodes.forEach(
                            (q, node) -> {
                                Point2D center =
                                        content.localToParent(
                                                q.getX() + QuestView.SIZE / 2,
                                                q.getY() + QuestView.SIZE / 2);
                                boolean inside = box.contains(center);
                                if (inside) selection.add(q);
                                else selection.remove(q);
                                node.pseudoClassStateChanged(SELECTED, inside);
                            });
                });
        setOnMouseReleased(
                e -> {
                    if (press == null || e.getButton() != MouseButton.PRIMARY) return;
                    boolean click =
                            !box.isVisible()
                                    && press.distance(e.getX(), e.getY()) < QuestView.THRESHOLD;
                    press = null;
                    box.setVisible(false);
                    if (click
                            && book.getEditMode()
                            && book.getTool() == Tool.CREATE
                            && hasRoom(1)) {
                        Point2D location = boundedPosition(e.getX(), e.getY());
                        book.history()
                                .editMap(
                                        page,
                                        () -> page.createQuest(location.getX(), location.getY()));
                    }
                });
    }

    void clearSelection() {
        selection.forEach(q -> nodes.get(q).pseudoClassStateChanged(SELECTED, false));
        selection.clear();
        press = null;
        box.setVisible(false);
    }

    void beginMarkerDrag(Quest q) {
        requestFocus();
        if (!selection.contains(q) && book.getTool() != Tool.CONNECT) clearSelection();
    }

    /** Move the selection rigidly in map coordinates, even at fractional zoom. */
    void moveMarker(Quest q, Point2D position) {
        if (!canMove()) return;
        if (finishMove == null) finishMove = book.history().beginMap(page);
        double dx = position.getX() - q.getX(), dy = position.getY() - q.getY();
        if (selection.contains(q))
            for (Quest other : selection) {
                if (other == q) continue;
                other.xProperty().set(other.getX() + dx);
                other.yProperty().set(other.getY() + dy);
            }
        q.xProperty().set(position.getX());
        q.yProperty().set(position.getY());
    }

    boolean moving() {
        return finishMove != null || linePress != null;
    }

    /** Record one movement regardless of how many drag events or selected nodes it involved. */
    void finishMove() {
        if (finishMove != null) finishMove.run();
        finishMove = null;
    }

    void deleteSelection() {
        if (structureOnly && !book.getEditMode()) return;
        if (selection.isEmpty()) return;
        Alert confirm =
                new Alert(
                        Alert.AlertType.CONFIRMATION,
                        "Delete selected quests (" + selection.size() + ") and their connections?",
                        ButtonType.CANCEL,
                        ButtonType.OK);
        confirm.initOwner(getScene().getWindow());
        confirm.setHeaderText("Delete selection");
        if (confirm.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK)
            book.history().editMap(page, () -> List.copyOf(selection).forEach(page::removeQuest));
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
                    if (structureOnly) {
                        event.consume();
                        open.accept(q);
                        return;
                    }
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
        selection.remove(q);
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
                    line.setCursor(canMove() ? Cursor.OPEN_HAND : Cursor.DEFAULT);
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
                    if (!canMove()) return;
                    requestFocus();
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
                    finishMove();
                    linePress = null;
                    lineMoved = false;
                    dragOrigins.clear();
                    if (!line.isHover()) clearLineGesture();
                    if (click && book.getTool() == Tool.DELETE)
                        book.history().editMap(page, () -> page.disconnect(source, dest));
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
        if (!lineMoved) finishMove = book.history().beginMap(page);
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
            case DELETE -> {
                if (selection.contains(q)) deleteSelection();
                else book.history().editMap(page, () -> page.removeQuest(q));
            }
            case CONNECT -> {
                if (pending == null) {
                    pending = q;
                    nodes.get(q).getStyleClass().add("connect-pending");
                } else {
                    if (q.getPrereqs().size() >= Limits.MAX_PREREQUISITES)
                        notifyUser(
                                "A quest can have up to "
                                        + Limits.MAX_PREREQUISITES
                                        + " prerequisites");
                    else book.history().editMap(page, () -> page.connect(pending, q));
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
