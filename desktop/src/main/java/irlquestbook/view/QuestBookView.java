package irlquestbook.view;

import irlquestbook.model.*;
import irlquestbook.service.*;

import javafx.beans.binding.Bindings;
import javafx.collections.ListChangeListener;
import javafx.geometry.*;
import javafx.scene.control.*;
import javafx.scene.input.*;
import javafx.scene.layout.*;
import javafx.util.Duration;

import org.kordamp.ikonli.feather.Feather;
import org.kordamp.ikonli.javafx.FontIcon;

import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** Lazily constructs page canvases and keeps the editor controls above the active one. */
public final class QuestBookView extends BorderPane {
    private final Map<Page, PageView> pages = new HashMap<>();
    private final StackPane canvas = new StackPane();
    private PageView current;
    private SidebarView sidebar;
    private PageView.Copy clipboard;
    private final QuestBook book;
    private final DesktopSettings settings;
    private final BiConsumer<Page, Quest> open;

    public QuestBookView(QuestBook book, Consumer<String> openLink, BiConsumer<Page, Quest> open) {
        this(
                book,
                openLink,
                open,
                AuthService.OFFLINE,
                AccountService.local(book),
                SharingService.LOCAL);
    }

    public QuestBookView(
            QuestBook book,
            Consumer<String> openLink,
            BiConsumer<Page, Quest> open,
            AuthService auth,
            AccountService accounts,
            SharingService sharing) {
        this(book, openLink, open, auth, accounts, sharing, new DesktopSettings());
    }

    public QuestBookView(
            QuestBook book,
            Consumer<String> openLink,
            BiConsumer<Page, Quest> open,
            AuthService auth,
            AccountService accounts,
            SharingService sharing,
            DesktopSettings settings) {
        this.settings = settings;
        this.book = book;
        this.open = open;
        setCenter(canvas);
        ToggleButton edit = new ToggleButton();
        FontIcon pencil = new FontIcon(Feather.EDIT_2);
        pencil.setIconSize(24);
        edit.setGraphic(pencil);
        edit.setAccessibleText("Edit book");
        Tooltip editHint = new Tooltip();
        editHint.getStyleClass().add("quest-tooltip");
        editHint.setShowDelay(Duration.millis(250));
        editHint.textProperty()
                .bind(
                        Bindings.when(book.editModeProperty())
                                .then(
                                        "Exit edit mode\n"
                                            + "Return to completing quests and claiming rewards.")
                                .otherwise(
                                        "Enter edit mode\n"
                                            + "Create, connect, or delete quests and edit pages."));
        edit.setTooltip(editHint);
        edit.getStyleClass().addAll("edit-toggle", "clickable");
        edit.setPrefSize(40, 40);
        edit.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        edit.selectedProperty().bindBidirectional(book.editModeProperty());
        ToolbarView toolbar = new ToolbarView(book, this::replay);
        toolbar.visibleProperty().bind(book.editModeProperty());
        toolbar.managedProperty().bind(toolbar.visibleProperty());
        toolbar.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        canvas.getChildren().addAll(edit, toolbar);
        StackPane.setAlignment(toolbar, Pos.TOP_CENTER);
        StackPane.setAlignment(edit, Pos.TOP_RIGHT);
        StackPane.setMargin(edit, new Insets(12));
        StackPane.setMargin(toolbar, new Insets(12));
        book.getPages()
                .addListener(
                        (ListChangeListener<Page>)
                                change -> {
                                    while (change.next())
                                        for (Page page : change.getRemoved()) {
                                            PageView removed = pages.remove(page);
                                            if (removed != null) {
                                                if (current == removed) select(null);
                                                removed.dispose();
                                            }
                                        }
                                });
        sidebar =
                new SidebarView(
                        book,
                        this::select,
                        openLink,
                        destination -> {
                            if (current != null) current.cancelConnection();
                            VBox sections;
                            if (destination == SidebarView.Destination.SETTINGS) {
                                SettingsView preferences =
                                        new SettingsView(
                                                settings,
                                                () ->
                                                        pages.values()
                                                                .forEach(
                                                                        p ->
                                                                                p.applySettings(
                                                                                        settings
                                                                                                .enabled())),
                                                this::returnToQuests);
                                setCenter(preferences);
                                sections = preferences.navigation();
                            } else if (destination == SidebarView.Destination.AVATAR) {
                                AvatarView avatar =
                                        new AvatarView(
                                                book.getProfile(),
                                                auth,
                                                accounts,
                                                this::returnToQuests);
                                setCenter(avatar);
                                sections = avatar.navigation();
                            } else {
                                AccountView account =
                                        new AccountView(
                                                book,
                                                auth,
                                                accounts,
                                                this::returnToQuests,
                                                settings);
                                setCenter(account);
                                sections = account.navigation();
                            }
                            sections.prefWidthProperty().bind(sidebar.prefWidthProperty());
                            setLeft(sections);
                            getCenter().requestFocus();
                        },
                        sharing,
                        auth);
        sidebar.prefWidthProperty().bind(widthProperty().multiply(0.25));
        setLeft(sidebar);
        addEventFilter(
                KeyEvent.KEY_PRESSED,
                e -> {
                    if (isDisabled()) return;
                    if (getCenter() != canvas) {
                        if (e.getCode() == KeyCode.ESCAPE) {
                            returnToQuests();
                            e.consume();
                        }
                        return;
                    }
                    if (e.getTarget() instanceof TextInputControl) return;
                    if (book.getEditMode()
                            && e.isShortcutDown()
                            && !e.isAltDown()
                            && (e.getCode() == KeyCode.Z
                                    || (e.getCode() == KeyCode.Y
                                            && e.isControlDown()
                                            && !e.isShiftDown()))) {
                        replay(e.getCode() == KeyCode.Y || e.isShiftDown());
                        e.consume();
                        return;
                    }
                    if (current == null) return;
                    if (e.isShortcutDown() && !e.isAltDown() && !e.isShiftDown()) {
                        if (e.getCode() == KeyCode.C) {
                            current.copySelection().ifPresent(copy -> clipboard = copy);
                            e.consume();
                        } else if (e.getCode() == KeyCode.V) {
                            current.paste(clipboard);
                            e.consume();
                        }
                        return;
                    }
                    if (e.getCode() == KeyCode.ESCAPE) {
                        current.cancelConnection();
                        current.clearSelection();
                    }
                    if (e.getCode() == KeyCode.DELETE || e.getCode() == KeyCode.BACK_SPACE) {
                        current.deleteSelection();
                        e.consume();
                    }
                    if (e.getCode() == KeyCode.HOME) {
                        current.resetPan();
                        e.consume();
                    }
                });
    }

    /** Keep the exit control pinned to the content area while the page scrolls. */
    static Button exitButton(String description, Runnable close) {
        Button exit = new Button("", new FontIcon(Feather.X));
        exit.setAccessibleText(description);
        exit.setTooltip(new Tooltip(description));
        exit.getStyleClass().addAll("profile-action", "account-exit", "clickable");
        exit.setOnAction(event -> close.run());
        StackPane.setAlignment(exit, Pos.TOP_RIGHT);
        StackPane.setMargin(exit, new Insets(12));
        return exit;
    }

    private void returnToQuests() {
        setCenter(canvas);
        setLeft(sidebar);
        canvas.requestFocus();
    }

    private void replay(boolean redo) {
        if (current != null && current.moving()) return;
        if (!(redo ? book.history().canRedoProperty() : book.history().canUndoProperty()).get())
            return;
        if (current != null) {
            current.cancelConnection();
            current.clearSelection();
        }
        Page affected = book.history().replay(redo);
        if (affected != null && pages.get(affected) != current)
            ((SidebarView) getLeft()).select(affected);
    }

    /** Number of materialized canvases, including previously visited pages. */
    int cachedPageCount() {
        return pages.size();
    }

    /** Hidden pages retain their canvas, never a partially selected connection. */
    private void select(Page page) {
        if (getCenter() instanceof AvatarView) returnToQuests();
        if (current != null) {
            current.cancelConnection();
            canvas.getChildren().remove(current);
        }
        current =
                page == null
                        ? null
                        : pages.computeIfAbsent(
                                page, p -> new PageView(p, book, q -> open.accept(p, q)));
        if (current != null) {
            current.applySettings(settings.enabled());
            canvas.getChildren().add(0, current);
        }
    }
}
