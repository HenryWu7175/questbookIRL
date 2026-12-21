package irlquestbook.view;

import irlquestbook.model.*;
import irlquestbook.service.AuthService;
import irlquestbook.service.CloudAccount;
import irlquestbook.service.SharingService;
import irlquestbook.shared.Limits;
import irlquestbook.shared.PageAccess;

import javafx.beans.binding.Bindings;
import javafx.collections.ListChangeListener;
import javafx.geometry.Pos;
import javafx.geometry.Side;
import javafx.scene.control.*;
import javafx.scene.input.*;
import javafx.scene.layout.*;

import org.kordamp.ikonli.feather.Feather;
import org.kordamp.ikonli.javafx.FontIcon;

import java.util.*;
import java.util.function.Consumer;

/** Keeps page rows in model order, separate from the add button and profile summary. */
final class SidebarView extends VBox {
    private final QuestBook book;

    enum Destination {
        ACCOUNT,
        AVATAR,
        SETTINGS
    }

    private final Consumer<Destination> openView;
    private final SharingService sharing;
    private final AuthService auth;
    private final Consumer<Page> show;
    private final VBox rows = new VBox();
    private final Map<Page, Button> buttons = new HashMap<>();
    private Page selected;
    private Page dragging;
    private HBox indicator;
    private final ScrollPane scroll = new ScrollPane(rows);

    SidebarView(QuestBook book, Consumer<Page> show, Consumer<String> openLink) {
        this(book, show, openLink, edit -> {}, SharingService.LOCAL, AuthService.OFFLINE);
    }

    SidebarView(
            QuestBook book,
            Consumer<Page> show,
            Consumer<String> openLink,
            Consumer<Destination> openView,
            SharingService sharing,
            AuthService auth) {
        this.auth = auth;
        this.openView = openView;
        this.sharing = sharing;
        this.book = book;
        this.show = show;
        getStyleClass().add("sidebar");
        Button add = pageAction("Add Page", Feather.PLUS, book::addPage);
        Button load =
                pageAction(
                        "Import Page",
                        Feather.UPLOAD,
                        () -> PageFiles.importPage(getScene().getWindow(), book));
        scroll.setFitToWidth(true);
        scroll.setMinHeight(0);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        getChildren().addAll(scroll, add, load, experiencePanel(book.getProfile(), openLink));
        book.getPages().forEach(this::append);
        if (!buttons.isEmpty()) select(book.getPages().getFirst());
        book.getPages()
                .addListener(
                        (ListChangeListener<Page>)
                                change -> {
                                    while (change.next()) {
                                        if (change.wasPermutated()) {
                                            rows.getChildren()
                                                    .setAll(
                                                            book.getPages().stream()
                                                                    .map(
                                                                            page ->
                                                                                    buttons.get(
                                                                                                    page)
                                                                                            .getParent())
                                                                    .toList());
                                            continue;
                                        }
                                        for (Page removed : change.getRemoved()) {
                                            rows.getChildren().remove(change.getFrom());
                                            buttons.remove(removed);
                                            if (selected == removed)
                                                select(
                                                        book.getPages().isEmpty()
                                                                ? null
                                                                : book.getPages().getFirst());
                                        }
                                        for (Page page : change.getAddedSubList()) {
                                            append(page);
                                            select(page);
                                        }
                                    }
                                });
    }

    /** These actions stay outside the scroll pane so long page lists cannot push them away. */
    private Button pageAction(String text, Feather icon, Runnable action) {
        Button button = new Button(text, new FontIcon(icon));
        button.getStyleClass().addAll("page-btn", "clickable");
        button.setMaxWidth(Double.MAX_VALUE);
        button.setMinHeight(Region.USE_PREF_SIZE);
        button.visibleProperty().bind(book.editModeProperty());
        button.managedProperty().bind(button.visibleProperty());
        button.disableProperty().bind(book.editModeProperty().not());
        button.setOnAction(event -> action.run());
        return button;
    }

    /** Keep level progress visible below the scrolling page list, including in edit mode. */
    private VBox experiencePanel(UserProfile profile, Consumer<String> openLink) {
        var total = profile.totalXPProperty();
        Label level = new Label("", new FontIcon(Feather.AWARD));
        level.getStyleClass().add("xp-level");
        level.textProperty()
                .bind(Bindings.createStringBinding(() -> "Level " + profile.getLevel(), total));
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        Label amount = new Label();
        amount.getStyleClass().add("xp-amount");
        amount.textProperty()
                .bind(
                        Bindings.createStringBinding(
                                () -> profile.getLevelXP() + "/" + Limits.XP_PER_LEVEL + " XP",
                                total));
        HBox header = new HBox(4, level, spacer, amount);
        header.setAlignment(Pos.CENTER_LEFT);

        ProgressBar progress = new ProgressBar();
        progress.setMaxWidth(Double.MAX_VALUE);
        progress.setAccessibleText("Progress toward the next level");
        progress.progressProperty()
                .bind(
                        Bindings.createDoubleBinding(
                                () -> (double) profile.getLevelXP() / Limits.XP_PER_LEVEL, total));
        Label remaining = new Label();
        remaining.getStyleClass().add("xp-remaining");
        remaining
                .textProperty()
                .bind(
                        Bindings.createStringBinding(
                                () ->
                                        (Limits.XP_PER_LEVEL - profile.getLevelXP())
                                                + " XP to level "
                                                + (profile.getLevel() + 1),
                                total));

        Region gap = new Region();
        HBox.setHgrow(gap, Priority.ALWAYS);
        HBox footer = new HBox(4, remaining, gap, accountMenu(openLink));
        footer.setAlignment(Pos.CENTER_LEFT);
        VBox panel = new VBox(8, header, progress, footer);
        panel.getStyleClass().add("xp-panel");
        panel.setMinHeight(Region.USE_PREF_SIZE);
        Tooltip lifetime = new Tooltip();
        lifetime.textProperty().bind(total.asString("%,d lifetime XP"));
        Tooltip.install(header, lifetime);
        progress.setTooltip(lifetime);
        remaining.setTooltip(lifetime);
        return panel;
    }

    /** Keep guest profile preferences available without a cloud connection. */
    private MenuButton accountMenu(Consumer<String> openLink) {
        MenuItem creators = new MenuItem("About the creators");
        creators.setOnAction(event -> openLink.accept("https://henrywu.carrd.co/"));
        MenuItem profile = new MenuItem("Account");
        profile.setOnAction(e -> openView.accept(Destination.ACCOUNT));
        MenuItem avatar = new MenuItem("Avatar");
        avatar.setOnAction(e -> openView.accept(Destination.AVATAR));
        MenuItem settings = new MenuItem("Settings");
        settings.setOnAction(e -> openView.accept(Destination.SETTINGS));
        MenuButton account = new MenuButton("", null, profile, avatar, settings, creators);
        var choice = book.getProfile().avatarProperty();
        account.graphicProperty()
                .bind(Bindings.createObjectBinding(() -> AvatarView.icon(choice.get()), choice));
        account.setAccessibleText("Account");
        account.setTooltip(new Tooltip("Account"));
        account.setPopupSide(Side.TOP);
        account.setMinSize(34, 34);
        account.setPrefSize(34, 34);
        account.setMaxSize(34, 34);
        account.getStyleClass().addAll("account-menu", "clickable");
        return account;
    }

    private void append(Page page) {
        Button button = new Button();
        button.textProperty().bind(page.nameProperty());
        var access = sharing.access(page.getId());
        String location =
                switch (access.scope()) {
                    case LOCAL -> "Local";
                    case OWNED -> "Owned";
                    case SHARED -> "Shared";
                };
        button.setTooltip(new Tooltip(location + " page"));
        if (access.scope() != PageAccess.Scope.LOCAL)
            button.setGraphic(new FontIcon(access.canManage() ? Feather.CLOUD : Feather.USERS));
        button.setOnAction(e -> select(page));
        button.setMaxWidth(Double.MAX_VALUE);
        button.getStyleClass().addAll("page-btn", "clickable");
        HBox.setHgrow(button, Priority.ALWAYS);
        TextField name = new TextField();
        name.textProperty().bindBidirectional(page.nameProperty());
        EditorLimits.name(name);
        name.textProperty()
                .addListener(
                        (obs, old, value) -> {
                            if (buttons.get(page) == button)
                                book.history().rename(page, old, value);
                        });
        name.setOnAction(e -> book.setEditMode(false));
        name.setOnMouseClicked(e -> select(page));
        HBox.setHgrow(name, Priority.ALWAYS);
        Button delete = new Button("", new FontIcon(Feather.TRASH_2));
        delete.setAccessibleText("Delete page");
        delete.getStyleClass().addAll("close-btn", "clickable");
        delete.setOnAction(
                e -> {
                    Alert confirm =
                            new Alert(
                                    Alert.AlertType.CONFIRMATION,
                                    "Delete " + page.getName() + " and all its quests?");
                    if (confirm.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK)
                        book.removePage(page);
                });
        button.visibleProperty().bind(book.editModeProperty().not());
        button.managedProperty().bind(button.visibleProperty());
        name.visibleProperty().bind(book.editModeProperty());
        name.managedProperty().bind(name.visibleProperty());
        delete.visibleProperty().bind(book.editModeProperty());
        delete.managedProperty().bind(delete.visibleProperty());
        button.setMinWidth(0);
        name.setMinWidth(0);
        Button share = new Button("", new FontIcon(Feather.SHARE_2));
        share.setAccessibleText("Share page");
        share.getStyleClass().addAll("share-page", "clickable");
        Tooltip hint = new Tooltip("Share page");
        hint.getStyleClass().add("quest-tooltip");
        share.setTooltip(hint);
        share.setOnAction(
                e -> {
                    if (auth instanceof CloudAccount account && account.currentUser().isPresent())
                        ShareDialog.openCloud(getScene().getWindow(), page, account.pages());
                    else
                        new ShareDialog(getScene().getWindow(), page, sharing.access(page.getId()))
                                .showAndWait();
                });
        HBox row = new HBox(3, button, name, share, delete);
        row.setAlignment(Pos.CENTER_LEFT);
        row.setMinHeight(40);
        share.visibleProperty().bind(row.hoverProperty());
        share.managedProperty().bind(share.visibleProperty());
        installReordering(page, button, row);
        rows.getChildren().add(book.getPages().indexOf(page), row);
        buttons.put(page, button);
    }

    /** Only the page button starts a local drag. The whole row accepts the drop. */
    private void installReordering(Page page, Button button, HBox row) {
        button.setOnDragDetected(
                event -> {
                    if (book.getEditMode() || !event.isPrimaryButtonDown()) return;
                    Dragboard board = button.startDragAndDrop(TransferMode.MOVE);
                    ClipboardContent content = new ClipboardContent();
                    content.put(PAGE_MOVE, "move");
                    board.setContent(content);
                    board.setDragView(button.snapshot(null, null), event.getX(), event.getY());
                    dragging = page;
                    button.disarm();
                    event.consume();
                });
        row.setOnDragOver(
                event -> {
                    if (!localDrag(event)) return;
                    event.acceptTransferModes(TransferMode.MOVE);
                    if (indicator != row) clearIndicator();
                    indicator = row;
                    boolean before = event.getY() < row.getHeight() / 2;
                    row.getStyleClass().removeAll("drop-before", "drop-after");
                    row.getStyleClass().add(before ? "drop-before" : "drop-after");
                    // Scroll near either edge so offscreen destinations can be reached in one drag.
                    double y = scroll.sceneToLocal(event.getSceneX(), event.getSceneY()).getY();
                    double height = scroll.getViewportBounds().getHeight();
                    double overflow = rows.getHeight() - height;
                    if (overflow > 0 && (y < 18 || y > height - 18))
                        scroll.setVvalue(
                                Math.clamp(
                                        scroll.getVvalue() + (y < 18 ? -6 : 6) / overflow, 0, 1));
                    event.consume();
                });
        row.setOnDragExited(
                event -> {
                    if (indicator == row) clearIndicator();
                });
        row.setOnDragDropped(
                event -> {
                    if (!localDrag(event)) return;
                    int gap =
                            book.getPages().indexOf(page)
                                    + (event.getY() < row.getHeight() / 2 ? 0 : 1);
                    clearIndicator();
                    event.setDropCompleted(book.movePage(dragging, gap));
                    event.consume();
                });
        button.setOnDragDone(
                event -> {
                    clearIndicator();
                    dragging = null;
                });
    }

    private static final DataFormat PAGE_MOVE = new DataFormat("application/x-irlquestbook-page");

    private boolean localDrag(DragEvent event) {
        return dragging != null
                && !book.getEditMode()
                && event.getGestureSource() == buttons.get(dragging);
    }

    private void clearIndicator() {
        if (indicator != null) indicator.getStyleClass().removeAll("drop-before", "drop-after");
        indicator = null;
    }

    void select(Page page) {
        if (buttons.containsKey(selected)) buttons.get(selected).getStyleClass().remove("selected");
        selected = page;
        if (page != null) buttons.get(page).getStyleClass().add("selected");
        show.accept(page);
    }
}
