package irlquestbook.view;

import static org.junit.jupiter.api.Assertions.*;

import irlquestbook.model.*;
import irlquestbook.service.*;
import irlquestbook.shared.CloudPage;
import irlquestbook.shared.Discussion;
import irlquestbook.shared.Limits;
import irlquestbook.shared.PageAccess;
import irlquestbook.shared.Profile;
import irlquestbook.shared.Profile.Avatar;

import javafx.application.Platform;
import javafx.css.PseudoClass;
import javafx.scene.*;
import javafx.scene.control.*;
import javafx.scene.input.*;
import javafx.scene.layout.*;
import javafx.scene.shape.Line;
import javafx.stage.Stage;
import javafx.stage.Window;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.*;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.concurrent.*;

/** Exercises real JavaFX scene nodes without showing windows. Requires a desktop toolkit. */
@EnabledOnOs(OS.WINDOWS)
class EditorTest {
    @Test
    void discussionShowsPlainTextAndRespectsModerationControls() throws Exception {
        onFx(
                () -> {
                    var doc =
                            CloudPages.capture(
                                    QuestBook.starterBook().getPages().getFirst(),
                                    java.util.Map.of());
                    var parent = new Stage();
                    parent.setScene(new Scene(new StackPane()));
                    var snapshot =
                            new CloudPage.Snapshot(
                                    1L, java.util.Map.of(), doc, PageAccess.Role.VIEWER);
                    var dialog = new CommentDialog(parent, null, snapshot, null, null);
                    var root = (VBox) dialog.getDialogPane().getContent();
                    var cards = (VBox) ((ScrollPane) root.getChildren().get(2)).getContent();
                    for (boolean allowed : new boolean[] {false, true}) {
                        var text = "<b>Plain_text</b>";
                        var item =
                                new Discussion.Comment(
                                        java.util.UUID.randomUUID(),
                                        1L,
                                        doc.quests().getFirst().id(),
                                        "Writer",
                                        text,
                                        "2026-12-24T00:00:00Z",
                                        false,
                                        true,
                                        allowed);
                        dialog.display(
                                new Discussion.Batch(java.util.List.of(item), false, allowed));
                        assertEquals(allowed, root.getChildren().getLast().isVisible());
                        assertEquals(
                                allowed,
                                cards.lookupAll(".button").stream()
                                        .anyMatch(
                                                n ->
                                                        n instanceof Button btn
                                                                && btn.getText().equals("Delete")));
                        assertEquals(text, ((Label) cards.lookup(".comment-body")).getText());
                        assertNotNull(cards.lookup(".comment-badge"));
                    }
                    return null;
                });
    }

    @Test
    void cloudProgressShowsOnlyTheRecipientsClaims() throws Exception {
        onFx(
                () -> {
                    var id = java.util.UUID.randomUUID();
                    var reward =
                            new CloudPage.Reward(java.util.UUID.randomUUID(), "Bonus", false, 50);
                    var node =
                            new CloudPage.Node(
                                    id,
                                    "Read",
                                    "Chapter one",
                                    0.0,
                                    0.0,
                                    true,
                                    java.util.List.of(),
                                    java.util.List.of(),
                                    java.util.List.of(reward),
                                    null);
                    var doc =
                            new CloudPage(
                                    java.util.UUID.randomUUID(),
                                    "Reading",
                                    java.util.List.of(node));
                    var parent = new Stage();
                    parent.setScene(new Scene(new StackPane()));
                    for (boolean mine : new boolean[] {true, false}) {
                        var progress =
                                new CloudPage.Progress(
                                        mine ? java.util.Set.of(id) : java.util.Set.of(),
                                        java.util.Map.of(id, "Alex"),
                                        0,
                                        java.util.List.of());
                        var snapshot =
                                new CloudPage.Snapshot(
                                        1L,
                                        java.util.Map.of(),
                                        doc,
                                        PageAccess.Role.EDITOR,
                                        progress);
                        var quest =
                                CloudPages.draft(doc).getPages().getFirst().getQuests().getFirst();
                        quest.setRewardRecipient(mine);
                        assertEquals(
                                mine ? QuestState.COMPLETED : QuestState.CLAIMED,
                                quest.stateProperty().get());
                        var dialog = new CloudProgressDialog(parent, snapshot, node, quest, true);
                        var scroll = (ScrollPane) dialog.getDialogPane().getContent();
                        var children = ((VBox) scroll.getContent()).getChildren();
                        assertTrue(
                                children.stream()
                                        .anyMatch(
                                                n ->
                                                        n instanceof Label l
                                                                && l.getText()
                                                                        .equals(
                                                                                mine
                                                                                        ? "Completed"
                                                                                              + " by You"
                                                                                        : "Completed"
                                                                                              + " by Alex")));
                        assertEquals(
                                mine,
                                children.stream()
                                        .anyMatch(
                                                n ->
                                                        n instanceof Button b
                                                                && b.getText()
                                                                        .equals(
                                                                                "Claim all"
                                                                                    + " rewards")));
                        if (mine) {
                            children.stream()
                                    .filter(
                                            n ->
                                                    n instanceof Button b
                                                            && b.getText()
                                                                    .equals("Claim all rewards"))
                                    .map(Button.class::cast)
                                    .findFirst()
                                    .orElseThrow()
                                    .fire();
                            assertEquals(CloudPage.Action.CLAIM_ALL, dialog.getResult().action());
                        }
                    }
                    return null;
                });
    }

    @Test
    void collaborativeHistoryOnlyAppearsWhenEditingWithWriteAccess(@TempDir Path dir)
            throws Exception {
        onFx(
                () -> {
                    var doc =
                            CloudPages.capture(
                                    QuestBook.starterBook().getPages().getFirst(),
                                    java.util.Map.of());
                    var parent = new Stage();
                    parent.setScene(new Scene(new StackPane()));
                    for (var role : PageAccess.Role.values()) {
                        var progress =
                                new CloudPage.Progress(
                                        java.util.Set.of(),
                                        java.util.Map.of(),
                                        0,
                                        java.util.List.of());
                        var window =
                                new CloudPageEditor(
                                        parent,
                                        java.util.UUID.randomUUID(),
                                        null,
                                        new CloudPage.Snapshot(
                                                1L, java.util.Map.of(), doc, role, progress, true),
                                        new DesktopSettings(dir.resolve("settings.properties")));
                        try {
                            var root = window.getScene().getRoot();
                            var edit =
                                    root.lookupAll(".button").stream()
                                            .filter(
                                                    n ->
                                                            n instanceof Button b
                                                                    && "Edit map"
                                                                            .equals(b.getText()))
                                            .findFirst();
                            assertEquals(role.canEdit(), edit.isPresent());
                            edit.ifPresent(n -> ((Button) n).fire());
                            var controls =
                                    root.lookupAll(".button").stream()
                                            .filter(
                                                    n ->
                                                            "Undo saved change"
                                                                            .equals(
                                                                                    n
                                                                                            .getAccessibleText())
                                                                    || "Redo saved change"
                                                                            .equals(
                                                                                    n
                                                                                            .getAccessibleText()))
                                            .toList();
                            assertEquals(role.canEdit() ? 2 : 0, controls.size());
                            assertTrue(controls.stream().allMatch(Node::isDisabled));
                        } finally {
                            window.dispose();
                        }
                    }
                    return null;
                });
    }

    @Test
    void cloudEditingToolsRequireWriteAccess(@TempDir Path dir) throws Exception {
        onFx(
                () -> {
                    var doc =
                            CloudPages.capture(
                                    QuestBook.starterBook().getPages().getFirst(),
                                    java.util.Map.of());
                    var parent = new Stage();
                    parent.setScene(new Scene(new StackPane()));
                    for (var role : PageAccess.Role.values()) {
                        var window =
                                new CloudPageEditor(
                                        parent,
                                        java.util.UUID.randomUUID(),
                                        null,
                                        new CloudPage.Snapshot(1L, java.util.Map.of(), doc, role),
                                        new DesktopSettings(dir.resolve("settings.properties")));
                        try {
                            var root = window.getScene().getRoot();
                            root.applyCss();
                            root.layout();
                            var buttons = root.lookupAll(".button");
                            assertEquals(
                                    role.canEdit(),
                                    buttons.stream()
                                            .anyMatch(
                                                    n ->
                                                            n instanceof Button b
                                                                    && "Save changes"
                                                                            .equals(b.getText())),
                                    role.name());
                            assertEquals(
                                    role.canEdit(),
                                    buttons.stream()
                                            .anyMatch(
                                                    n ->
                                                            "Auto-format all questlines on this page"
                                                                    .equals(n.getAccessibleText())),
                                    role.name());
                        } finally {
                            window.dispose();
                        }
                    }
                    return null;
                });
    }

    @Test
    void deviceSettingsSaveAcrossSectionsWithoutChangingTheMap(@TempDir Path dir) throws Exception {
        onFx(
                () -> {
                    var path = dir.resolve("settings.properties");
                    var settings = new DesktopSettings(path);
                    var book = QuestBook.starterBook();
                    var before = BookData.capture(book);
                    var view =
                            new QuestBookView(
                                    book,
                                    url -> fail(),
                                    (p, q) -> fail(),
                                    AuthService.OFFLINE,
                                    AccountService.local(book),
                                    SharingService.LOCAL,
                                    settings);
                    new Scene(view, 800, 550);
                    view.applyCss();
                    view.layout();
                    PageView map = (PageView) view.lookup(".page");
                    MenuButton zoom = (MenuButton) map.lookup(".zoom-menu");
                    zoom.getItems().getLast().fire();
                    var menu = ((MenuButton) view.lookup(".account-menu")).getItems().get(2);
                    assertFalse(menu.isDisable());
                    menu.fire();
                    view.applyCss();
                    view.layout();
                    assertSame(view.getLeft(), view.lookup(".settings-navigation"));
                    assertTrue(button(view, "Save settings").isDisabled());
                    setting(view, DesktopSettings.Option.LEGEND).fire();
                    button(view, "Controls").fire();
                    setting(view, DesktopSettings.Option.WHEEL_ZOOM).fire();
                    assertTrue(setting(view, DesktopSettings.Option.REVERSE_ZOOM).isDisabled());
                    button(view, "Editing").fire();
                    setting(view, DesktopSettings.Option.EDIT_ONLY_DRAG).fire();
                    button(view, "Shortcuts").fire();
                    assertTrue(map.lookup(".quest-legend").isVisible());
                    button(view, "Save settings").fire();
                    assertFalse(map.lookup(".quest-legend").isVisible());
                    assertEquals(settings.enabled(), new DesktopSettings(path).enabled());
                    button(view, "Restore defaults").fire();
                    topRightExit(view).fire();
                    assertSame(map, view.lookup(".page"));
                    assertEquals("200%", zoom.getText());
                    assertFalse(map.lookup(".quest-legend").isVisible());
                    var quest = book.getPages().getFirst().getQuests().getFirst();
                    map.moveMarker(quest, new javafx.geometry.Point2D(123, 456));
                    assertEquals(before, BookData.capture(book));
                    menu.fire();
                    view.applyCss();
                    view.layout();
                    button(view, "Restore defaults").fire();
                    button(view, "Save settings").fire();
                    assertEquals(DesktopSettings.defaults(), new DesktopSettings(path).enabled());
                    assertTrue(map.lookup(".quest-legend").isVisible());
                    return null;
                });
    }

    private static CheckBox setting(Parent root, DesktopSettings.Option option) {
        return (CheckBox)
                root.lookupAll(".settings-switch").stream()
                        .filter(node -> node.getUserData() == option)
                        .findFirst()
                        .orElseThrow();
    }

    @Test
    void accountNoticeExpiresAndNavigationDoesNotReplayIt() throws Exception {
        class Session implements AuthService {
            Runnable listener;
            String message = "Previous update";

            public java.util.Optional<java.util.UUID> currentUser() {
                return java.util.Optional.empty();
            }

            public boolean available(Action action) {
                return false;
            }

            public void start(Action action) {
                fail();
            }

            public String message() {
                return message;
            }

            public void listen(Runnable change) {
                listener = change;
            }
        }
        Session auth = new Session();
        CountDownLatch hidden = new CountDownLatch(1);
        onFx(
                () -> {
                    var book = QuestBook.starterBook();
                    var view =
                            new AccountView(
                                    book,
                                    auth,
                                    AccountService.local(book),
                                    () -> {},
                                    new DesktopSettings());
                    var scene =
                            new Scene(
                                    new BorderPane(view, null, null, null, view.navigation()),
                                    850,
                                    600);
                    scene.getRoot().applyCss();
                    var notice = (Label) view.lookup(".account-notice");
                    assertFalse(notice.isVisible());
                    auth.message = "Saving";
                    auth.listener.run();
                    assertTrue(notice.isVisible());
                    auth.message = "Profile saved.";
                    auth.listener.run();
                    assertEquals(auth.message, notice.getText());
                    assertNull(view.lookup(".account-view .account-notice"));
                    notice.visibleProperty()
                            .addListener(
                                    (obs, old, visible) -> {
                                        if (!visible) {
                                            button(view.navigation(), "Security").fire();
                                            if (!notice.isVisible()) hidden.countDown();
                                        }
                                    });
                    return null;
                });
        assertFalse(hidden.await(9, TimeUnit.SECONDS));
        assertTrue(hidden.await(4, TimeUnit.SECONDS));
    }

    @Test
    void offlineAccountRoutesPreserveMapAndOnlySaveLocalPreferences(@TempDir Path dir)
            throws Exception {
        onFx(
                () -> {
                    QuestBook book = QuestBook.starterBook();
                    QuestBookView view =
                            new QuestBookView(
                                    book,
                                    url -> fail("Unexpected external link"),
                                    (p, q) -> fail());
                    new Scene(view, 800, 550);
                    view.applyCss();
                    view.layout();
                    Node map = view.lookup(".page");
                    MenuButton menu = (MenuButton) view.lookup(".account-menu");
                    menu.getItems().getFirst().fire();
                    view.applyCss();
                    view.layout();
                    assertInstanceOf(AccountView.class, view.getCenter());
                    assertFalse(view.getLeft().isDisabled());
                    assertNull(view.getLeft().lookup(".account-exit"));
                    assertThrows(
                            java.util.NoSuchElementException.class, () -> button(view, "Avatar"));
                    Button exit = topRightExit(view);
                    for (String section :
                            java.util.List.of(
                                    "Cloud pages", "Security", "Devices", "Privacy", "Profile")) {
                        button(view, section).fire();
                        assertEquals(
                                section,
                                ((Label) view.getCenter().lookup(".profile-title")).getText());
                        assertTrue(
                                view.getCenter().lookupAll(".label").stream()
                                        .anyMatch(
                                                n ->
                                                        n instanceof Label label
                                                                && "Sign in to view this content"
                                                                        .equals(label.getText())));
                        assertNull(view.lookup(".account-back"));
                        assertThrows(
                                java.util.NoSuchElementException.class,
                                () -> button(view, "Go to profile"));
                        for (String action : java.util.List.of("Sign in", "Create account")) {
                            button(view, action).fire();
                            assertTrue(button(view, "Continue in browser").isDisabled());
                            assertNull(view.lookup(".password-field"));
                            Button back = (Button) view.lookup(".account-back");
                            assertTrue(back.getText().isEmpty());
                            assertNotNull(back.getGraphic());
                            back.fire();
                            assertEquals(
                                    section,
                                    ((Label) view.getCenter().lookup(".profile-title")).getText());
                        }
                    }
                    exit.fire();
                    assertSame(map, view.lookup(".page"));
                    menu.getItems().get(1).fire();
                    view.applyCss();
                    view.layout();
                    assertInstanceOf(AvatarView.class, view.getCenter());
                    assertSame(view.getLeft(), view.lookup(".avatar-navigation"));
                    assertNull(view.lookup(".account-navigation"));
                    exit = topRightExit(view);
                    assertNull(view.lookup(".account-back"));
                    assertNull(view.getCenter().lookup(".text-field"));
                    String originalName = book.getProfile().getUsername();
                    ToggleButton star =
                            (ToggleButton)
                                    view.lookupAll(".avatar-choice").stream()
                                            .filter(n -> "star".equals(n.getAccessibleText()))
                                            .findFirst()
                                            .orElseThrow();
                    star.fire();
                    assertNotEquals(Avatar.STAR, book.getProfile().avatarProperty().get());
                    Button save = button(view, "Save avatar");
                    for (String category :
                            java.util.List.of(
                                    "Hats",
                                    "Profile icon rings",
                                    "Quest completion effects",
                                    "App color themes")) {
                        button(view, category).fire();
                        view.applyCss();
                        view.layout();
                        assertEquals(
                                category,
                                ((Label) view.getCenter().lookup(".profile-title")).getText());
                        assertNotNull(view.lookup(".avatar-empty"));
                        assertNull(view.lookup(".avatar-choice"));
                        assertFalse(save.isDisabled());
                        assertTrue(
                                save.localToScene(save.getBoundsInLocal()).getMaxX()
                                        > view.getWidth() - 40);
                        assertTrue(
                                save.localToScene(save.getBoundsInLocal()).getMaxY()
                                        > view.getHeight() - 40);
                    }
                    button(view, "Profile icons").fire();
                    assertTrue(star.isSelected());
                    button(view, "Save avatar").fire();
                    assertTrue(save.isDisabled());
                    exit.fire();
                    assertInstanceOf(SidebarView.class, view.getLeft());
                    assertSame(map, view.lookup(".page"));
                    assertFalse(view.getLeft().isDisabled());
                    PageRepository store = new JsonPersistence(dir.resolve("guest.json"));
                    store.save(BookData.capture(book));
                    var loaded = store.load().orElseThrow().getProfile();
                    assertEquals(originalName, loaded.getUsername());
                    assertEquals(Avatar.STAR, loaded.avatarProperty().get());

                    // The menu shortcut enters Avatar directly, and closing discards previews.
                    menu.getItems().get(1).fire();
                    view.applyCss();
                    view.layout();
                    assertInstanceOf(AvatarView.class, view.lookup(".avatar-view"));
                    assertInstanceOf(AvatarView.class, view.getCenter());
                    assertTrue(button(view, "Save avatar").isDisabled());
                    ((ToggleButton)
                                    view.lookupAll(".avatar-choice").stream()
                                            .filter(n -> "heart".equals(n.getAccessibleText()))
                                            .findFirst()
                                            .orElseThrow())
                            .fire();
                    ((Button) view.lookup(".account-exit")).fire();
                    assertSame(map, view.lookup(".page"));
                    assertEquals(Avatar.STAR, book.getProfile().avatarProperty().get());
                    return null;
                });
    }

    @Test
    void testSessionAndSharePermissionsStaySeparateFromGuestData() throws Exception {
        onFx(
                () -> {
                    QuestBook book = QuestBook.starterBook();
                    BookData before = BookData.capture(book);
                    var id = java.util.UUID.randomUUID();
                    AuthService fake =
                            new AuthService() {
                                boolean active = true;

                                public java.util.Optional<java.util.UUID> currentUser() {
                                    return active
                                            ? java.util.Optional.of(id)
                                            : java.util.Optional.empty();
                                }

                                public boolean available(Action action) {
                                    return action == Action.SIGN_OUT;
                                }

                                public void start(Action action) {
                                    assertEquals(Action.SIGN_OUT, action);
                                    active = false;
                                }
                            };
                    AccountService accounts =
                            user ->
                                    user.isPresent()
                                            ? new Profile("Cloud user", Avatar.STAR, 212, 3, 8, 6)
                                            : AccountService.local(book).profile(user);
                    SharingService sharing =
                            page ->
                                    new PageAccess(
                                            PageAccess.Scope.SHARED,
                                            PageAccess.Role.COMMENTER,
                                            PageAccess.Visibility.ANYONE_WITH_LINK);
                    QuestBookView view =
                            new QuestBookView(
                                    book, url -> fail(), (p, q) -> {}, fake, accounts, sharing);
                    Stage stage = new Stage();
                    stage.setScene(new Scene(view, 800, 550));
                    view.applyCss();
                    view.layout();
                    assertEquals("Shared page", button(view, "myquests").getTooltip().getText());
                    Page page = book.getPages().getFirst();
                    ShareDialog dialog = new ShareDialog(stage, page, sharing.access(page.getId()));
                    assertTrue(
                            dialog.getDialogPane().lookupAll(".combo-box").stream()
                                    .allMatch(Node::isDisabled));
                    ((MenuButton) view.lookup(".account-menu")).getItems().getFirst().fire();
                    view.applyCss();
                    view.layout();
                    assertTrue(button(view, "Edit profile").isDisabled());
                    button(view, "Sign out").fire();
                    assertTrue(fake.currentUser().isEmpty());
                    assertNotNull(button(view, "Sign in"));
                    assertEquals(before, BookData.capture(book));
                    stage.close();
                    return null;
                });
    }

    @Test
    void pageNameTypingAndFormattingAreSeparateUndoSteps() throws Exception {
        onFx(
                () -> {
                    QuestBook book = QuestBook.starterBook();
                    Page page = book.getPages().getFirst();
                    QuestBookView view = new QuestBookView(book, url -> {}, (p, q) -> {});
                    new Scene(view, 900, 600);
                    view.applyCss();
                    view.layout();
                    book.setEditMode(true);
                    TextField name = (TextField) view.lookup(".text-field");
                    name.setText("A");
                    name.setText("ABC");
                    BookData before = BookData.capture(book);
                    PageView map = (PageView) view.lookup(".page");
                    mapButton(map, "Auto-format all questlines on this page").fire();
                    assertNotEquals(before, BookData.capture(book));
                    shortcut(map, KeyCode.Z);
                    assertEquals(before, BookData.capture(book));
                    shortcut(map, KeyCode.Z);
                    assertEquals("myquests", page.getName());
                    shortcut(map, KeyCode.Y);
                    assertEquals("ABC", name.getText());
                    return null;
                });
    }

    @Test
    void historyGroupsMovesRestoresConnectionsAndOnlyRunsWhileEditing() throws Exception {
        onFx(
                () -> {
                    QuestBook book = new QuestBook();
                    Page page = book.addPage();
                    Quest a = page.createQuest(60, 80), b = page.createQuest(170, 120);
                    page.connect(a, b);
                    QuestBookView view = new QuestBookView(book, url -> {}, (p, q) -> {});
                    new Scene(view, 900, 600);
                    view.applyCss();
                    view.layout();
                    PageView map = (PageView) view.lookup(".page");
                    ToolbarView tools =
                            (ToolbarView)
                                    view.lookupAll(".edit-toggle").stream()
                                            .map(Node::getParent)
                                            .filter(ToolbarView.class::isInstance)
                                            .findFirst()
                                            .orElseThrow();
                    assertFalse(tools.isVisible());
                    book.setEditMode(true);
                    assertTrue(tools.isVisible());
                    Button undo = (Button) tools.getChildren().get(4),
                            redo = (Button) tools.getChildren().get(5);
                    assertTrue(undo.isDisabled());
                    assertTrue(redo.isDisabled());
                    Node first = map.lookup(".quest");
                    first.fireEvent(mouse(MouseEvent.MOUSE_PRESSED, 300, 80));
                    first.fireEvent(mouse(MouseEvent.MOUSE_DRAGGED, 320, 90));
                    first.fireEvent(mouse(MouseEvent.MOUSE_DRAGGED, 340, 100));
                    first.fireEvent(mouse(MouseEvent.MOUSE_RELEASED, 340, 100));
                    assertEquals(100, a.getX());
                    undo.fire();
                    assertEquals(60, a.getX());
                    assertTrue(undo.isDisabled());
                    redo.fire();
                    assertEquals(100, a.getX());
                    book.setTool(Tool.DELETE);
                    click(first);
                    assertEquals(1, page.getQuests().size());
                    shortcut(map, KeyCode.Z);
                    assertSame(a, page.getQuests().getFirst());
                    assertSame(a, b.getPrereqs().getFirst());
                    assertEquals(1, map.lookupAll(".quest-connector").size());
                    shortcut(map, KeyCode.Y);
                    assertEquals(1, page.getQuests().size());
                    shortcut(map, KeyCode.Z);
                    map.fireEvent(
                            new KeyEvent(
                                    KeyEvent.KEY_PRESSED,
                                    "",
                                    "",
                                    KeyCode.Z,
                                    true,
                                    true,
                                    false,
                                    false));
                    assertEquals(1, page.getQuests().size());
                    shortcut(map, KeyCode.Z);
                    book.setTool(Tool.CREATE);
                    click(map);
                    assertEquals(3, page.getQuests().size());
                    assertTrue(redo.isDisabled());
                    book.setEditMode(false);
                    shortcut(map, KeyCode.Z);
                    assertEquals(3, page.getQuests().size());
                    book.setEditMode(true);
                    assertTrue(undo.isDisabled());
                    return null;
                });
    }

    @Test
    void undoWorksAcrossDeletedPagesAndClosedQuestEditors() throws Exception {
        onFx(
                () -> {
                    QuestBook book = new QuestBook();
                    Page page = book.addPage();
                    Quest q = page.createQuest(0, 0);
                    q.complete();
                    QuestBookView view = new QuestBookView(book, url -> {}, (p, node) -> {});
                    new Scene(view, 900, 600);
                    view.applyCss();
                    view.layout();
                    book.setEditMode(true);
                    QuestDetailView details =
                            new QuestDetailView(new StackPane(), page, q, book, () -> {});
                    q.nameProperty().set("Changed");
                    button(details, "Add subtask").fire();
                    button(details, "Add XP").fire();
                    button(details, "X").fire();
                    shortcut(view, KeyCode.Z);
                    assertEquals("New Quest", q.getName());
                    assertTrue(q.isCompleted());
                    assertTrue(q.getRewards().isEmpty());
                    shortcut(view, KeyCode.Y);
                    assertEquals("Changed", q.getName());
                    assertEquals(1, q.getSubtasks().size());
                    assertEquals(1, q.getRewards().size());
                    book.removePage(page);
                    shortcut(view, KeyCode.Z);
                    assertSame(page, book.getPages().getFirst());
                    assertNotNull(view.lookup(".page"));
                    button(view, "Add Page").fire();
                    Page second = book.getPages().getLast();
                    book.removePage(page);
                    shortcut(view, KeyCode.Z);
                    assertEquals(java.util.List.of(page, second), book.getPages());
                    shortcut(view, KeyCode.Z);
                    assertEquals(java.util.List.of(page), book.getPages());
                    assertNotNull(view.lookup(".page"));
                    return null;
                });
    }

    @Test
    void zoomAndReverseBoxDragOperateInMapCoordinates() throws Exception {
        onFx(
                () -> {
                    QuestBook book = new QuestBook();
                    Page page = book.addPage();
                    Quest a = page.createQuest(200, 150),
                            b = page.createQuest(300, 200),
                            other = page.createQuest(420, 230);
                    PageView map = new PageView(page, book, q -> fail("Drag opened a quest"));
                    new Scene(map, 600, 400);
                    map.applyCss();
                    map.layout();
                    MenuButton zoom = (MenuButton) map.lookup(".zoom-menu");
                    assertEquals(javafx.geometry.Side.TOP, zoom.getPopupSide());
                    assertTrue(zoom.getTooltip().getStyleClass().contains("quest-tooltip"));
                    assertEquals(
                            java.util.List.of("50%", "75%", "100%", "125%", "150%", "175%", "200%"),
                            zoom.getItems().stream().map(MenuItem::getText).toList());
                    zoom.getItems().getLast().fire();
                    assertEquals("200%", zoom.getText());
                    Node first = map.lookup(".quest");
                    assertEquals(100, first.localToScene(0, 0).getX(), .01);
                    map.fireEvent(mouse(MouseEvent.MOUSE_PRESSED, 380, 280));
                    map.fireEvent(mouse(MouseEvent.MOUSE_DRAGGED, 70, 70));
                    map.fireEvent(mouse(MouseEvent.MOUSE_RELEASED, 70, 70));
                    assertEquals(2, map.copySelection().orElseThrow().size());
                    first.fireEvent(mouse(MouseEvent.MOUSE_PRESSED, 130, 130));
                    first.fireEvent(mouse(MouseEvent.MOUSE_DRAGGED, 170, 150));
                    first.fireEvent(mouse(MouseEvent.MOUSE_RELEASED, 170, 150));
                    assertEquals(220, a.getX(), .01);
                    assertEquals(320, b.getX(), .01);
                    assertEquals(210, b.getY(), .01);
                    assertEquals(420, other.getX(), .01);
                    click(map);
                    assertTrue(map.copySelection().isEmpty());
                    map.resetPan();
                    assertEquals("100%", zoom.getText());
                    ScrollEvent wheelUp =
                            new ScrollEvent(
                                    ScrollEvent.SCROLL,
                                    220,
                                    160,
                                    220,
                                    160,
                                    false,
                                    false,
                                    false,
                                    false,
                                    false,
                                    false,
                                    0,
                                    40,
                                    0,
                                    40,
                                    ScrollEvent.HorizontalTextScrollUnits.NONE,
                                    0,
                                    ScrollEvent.VerticalTextScrollUnits.NONE,
                                    0,
                                    0,
                                    null);
                    map.fireEvent(wheelUp);
                    assertEquals("125%", zoom.getText());
                    assertEquals(220, first.localToScene(0, 0).getX(), .01);
                    map.applySettings(java.util.Set.of());
                    map.fireEvent(wheelUp);
                    assertEquals("125%", zoom.getText());
                    assertFalse(map.showNames());
                    map.applySettings(
                            java.util.Set.of(
                                    DesktopSettings.Option.WHEEL_ZOOM,
                                    DesktopSettings.Option.REVERSE_ZOOM));
                    map.fireEvent(wheelUp);
                    assertEquals("100%", zoom.getText());
                    map.dispose();
                    return null;
                });
    }

    @Test
    void rightDragSuppressesBothPressAndReleaseMenus() throws Exception {
        onFx(
                () -> {
                    QuestBook book = QuestBook.starterBook();
                    PageView map = new PageView(book.getPages().getFirst(), book, q -> fail());
                    Stage owner = new Stage();
                    owner.setOpacity(0);
                    owner.setScene(new Scene(map, 600, 400));
                    owner.show();
                    try {
                        for (Node target : java.util.List.of(map, map.lookup(".quest"))) {
                            target.fireEvent(right(MouseEvent.MOUSE_PRESSED, 30, 30));
                            target.fireEvent(
                                    new ContextMenuEvent(
                                            ContextMenuEvent.CONTEXT_MENU_REQUESTED,
                                            30,
                                            30,
                                            100,
                                            100,
                                            false,
                                            null));
                            target.fireEvent(right(MouseEvent.MOUSE_DRAGGED, 70, 70));
                            target.fireEvent(right(MouseEvent.MOUSE_RELEASED, 70, 70));
                            target.fireEvent(
                                    new ContextMenuEvent(
                                            ContextMenuEvent.CONTEXT_MENU_REQUESTED,
                                            70,
                                            70,
                                            140,
                                            140,
                                            false,
                                            null));
                            assertTrue(
                                    Window.getWindows().stream()
                                            .noneMatch(ContextMenu.class::isInstance));
                        }
                        map.fireEvent(right(MouseEvent.MOUSE_PRESSED, 20, 20));
                        map.fireEvent(
                                new ContextMenuEvent(
                                        ContextMenuEvent.CONTEXT_MENU_REQUESTED,
                                        20,
                                        20,
                                        100,
                                        100,
                                        false,
                                        null));
                        map.fireEvent(right(MouseEvent.MOUSE_RELEASED, 20, 20));
                        assertTrue(
                                Window.getWindows().stream()
                                        .anyMatch(ContextMenu.class::isInstance));
                    } finally {
                        map.dispose();
                        owner.close();
                    }
                    return null;
                });
    }

    @Test
    void pageMovesPreserveCanvasAndSavedOrderAndRequireNormalMode(@TempDir Path dir)
            throws Exception {
        onFx(
                () -> {
                    QuestBook book = new QuestBook();
                    Page first = book.addPage(), middle = book.addPage(), last = book.addPage();
                    first.setName("First");
                    middle.setName("Middle");
                    last.setName("Last");
                    QuestBookView view = new QuestBookView(book, url -> {}, (p, q) -> {});
                    new Scene(view, 900, 600);
                    view.applyCss();
                    view.layout();
                    Button source = button(view, "First");
                    Node canvas = view.lookup(".page");
                    assertNotNull(canvas);
                    assertTrue(book.movePage(first, 3));
                    assertEquals(java.util.List.of(middle, last, first), book.getPages());
                    assertSame(canvas, view.lookup(".page"));
                    assertTrue(source.getStyleClass().contains("selected"));
                    assertSame(
                            source.getParent(),
                            source.getParent().getParent().getChildrenUnmodifiable().getLast());
                    JsonPersistence store = new JsonPersistence(dir.resolve("book.json"));
                    store.save(BookData.capture(book));
                    assertEquals(
                            java.util.List.of("Middle", "Last", "First"),
                            store.load().orElseThrow().getPages().stream()
                                    .map(Page::getName)
                                    .toList());
                    assertFalse(book.movePage(first, 2));
                    book.setEditMode(true);
                    assertFalse(source.isVisible());
                    assertFalse(book.movePage(first, 0));
                    assertSame(first, book.getPages().getLast());
                    book.setEditMode(false);
                    assertTrue(book.movePage(first, 0));
                    assertSame(first, book.getPages().getFirst());
                    assertSame(canvas, view.lookup(".page"));
                    return null;
                });
    }

    @Test
    void taskAndRewardControlsReopenAfterRemoval() throws Exception {
        onFx(
                () -> {
                    QuestBook book = new QuestBook();
                    book.setEditMode(true);
                    Page page = book.addPage();
                    Quest q = page.createQuest(0, 0);
                    QuestDetailView panel =
                            new QuestDetailView(new StackPane(), page, q, book, () -> {});
                    Button task = button(panel, "Add subtask");
                    Button reward = button(panel, "Add reward");
                    Button xp = button(panel, "Add XP");
                    Spinner<?> amount = (Spinner<?>) panel.lookup(".spinner");
                    assertEquals(
                            100_000,
                            ((SpinnerValueFactory.IntegerSpinnerValueFactory)
                                            amount.getValueFactory())
                                    .getMax());
                    for (int i = 0; i < 99; i++) q.addSubtask(new Subtask("Step"));
                    for (int i = 0; i < 49; i++) q.addReward(new Reward("Prize"));
                    task.fire();
                    xp.fire();
                    assertTrue(task.isDisabled());
                    assertTrue(reward.isDisabled());
                    assertTrue(xp.isDisabled());
                    q.removeSubtask(q.getSubtasks().getLast());
                    q.removeReward(q.getRewards().getLast());
                    assertFalse(task.isDisabled());
                    assertFalse(reward.isDisabled());
                    assertFalse(xp.isDisabled());
                    return null;
                });
    }

    @Test
    void sharingAppearsOnRowHoverAndCannotPublish() throws Exception {
        onFx(
                () -> {
                    QuestBook book = QuestBook.starterBook();
                    book.addPage();
                    SidebarView sidebar = new SidebarView(book, p -> {}, url -> fail());
                    Stage stage = new Stage();
                    stage.setScene(new Scene(sidebar, 200, 550));
                    sidebar.applyCss();
                    sidebar.layout();
                    var shares = sidebar.lookupAll(".share-page");
                    assertEquals(2, shares.size());
                    Node share = shares.iterator().next();
                    for (boolean edit : new boolean[] {false, true}) {
                        book.setEditMode(edit);
                        assertFalse(share.isVisible());
                        share.getParent().fireEvent(mouse(MouseEvent.MOUSE_ENTERED, 10, 10));
                        assertTrue(share.isVisible());
                        assertEquals(1, shares.stream().filter(Node::isVisible).count());
                        share.getParent().fireEvent(mouse(MouseEvent.MOUSE_EXITED, 10, 10));
                        assertFalse(share.isVisible());
                    }
                    ShareDialog dialog = new ShareDialog(stage, book.getPages().getFirst());
                    DialogPane pane = dialog.getDialogPane();
                    assertTrue(button(pane, "Send").isDisabled());
                    assertTrue(button(pane, "Copy link").isDisabled());
                    ComboBox<?> access =
                            (ComboBox<?>)
                                    pane.lookupAll(".combo-box").stream()
                                            .filter(
                                                    c ->
                                                            "General access"
                                                                    .equals(c.getAccessibleText()))
                                            .findFirst()
                                            .orElseThrow();
                    ComboBox<?> role =
                            (ComboBox<?>)
                                    pane.lookupAll(".combo-box").stream()
                                            .filter(c -> "Link role".equals(c.getAccessibleText()))
                                            .findFirst()
                                            .orElseThrow();
                    assertTrue(role.isDisabled());
                    access.getSelectionModel().selectLast();
                    assertFalse(role.isDisabled());
                    assertEquals(
                            java.util.List.of("Viewer", "Commenter", "Editor"), role.getItems());
                    assertTrue(button(pane, "Copy link").isDisabled());
                    stage.close();
                    return null;
                });
    }

    @Test
    void editorRejectsOversizedPastesAndAllowsShorteningLegacyText() throws Exception {
        onFx(
                () -> {
                    TextField field = new TextField("x".repeat(Limits.MAX_NAME + 2));
                    EditorLimits.name(field);
                    field.deleteText(0, 1);
                    assertEquals(Limits.MAX_NAME + 1, field.getLength());
                    field.deleteText(0, 1);
                    field.appendText("extra");
                    assertEquals(Limits.MAX_NAME, field.getLength());
                    TextArea area = new TextArea();
                    EditorLimits.description(area);
                    area.appendText("x".repeat(Limits.MAX_DESCRIPTION));
                    area.appendText("extra");
                    assertEquals(Limits.MAX_DESCRIPTION, area.getLength());
                    return null;
                });
    }

    private static void shortcut(Node target, KeyCode code) {
        boolean mac = System.getProperty("os.name").startsWith("Mac");
        target.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, false, !mac, false, mac));
    }

    @Test
    void shortcutsCopyMarkersOrWholeChainsAcrossPages() throws Exception {
        onFx(
                () -> {
                    QuestBook book = QuestBook.starterBook();
                    Page first = book.getPages().getFirst();
                    QuestBookView view = new QuestBookView(book, url -> {}, (p, q) -> {});
                    new Scene(view, 900, 600);
                    view.applyCss();
                    view.layout();
                    PageView map = (PageView) view.lookup(".page");
                    Node marker = map.lookup(".quest");
                    marker.fireEvent(mouse(MouseEvent.MOUSE_ENTERED, 80, 135));
                    shortcut(map, KeyCode.C);
                    marker.fireEvent(mouse(MouseEvent.MOUSE_EXITED, 80, 135));
                    map.fireEvent(mouse(MouseEvent.MOUSE_MOVED, 450, 250));
                    shortcut(map, KeyCode.P);
                    assertEquals(4, first.getQuests().size());
                    shortcut(map, KeyCode.V);
                    assertEquals(5, first.getQuests().size());
                    assertTrue(first.getQuests().getLast().getPrereqs().isEmpty());
                    Node connector = map.lookup(".connector-target");
                    connector.fireEvent(mouse(MouseEvent.MOUSE_ENTERED, 120, 150));
                    shortcut(map, KeyCode.C);
                    book.setEditMode(true);
                    button(view, "Add Page").fire();
                    book.setEditMode(false);
                    Page second = book.getPages().getLast();
                    PageView destination = (PageView) view.lookup(".page");
                    view.applyCss();
                    view.layout();
                    shortcut(destination, KeyCode.V);
                    assertEquals(4, second.getQuests().size());
                    assertEquals(3, destination.lookupAll(".quest-connector").size());
                    book.setEditMode(true);
                    shortcut(view.lookup(".text-field"), KeyCode.V);
                    assertEquals(4, second.getQuests().size());
                    shortcut(destination, KeyCode.V);
                    assertEquals(8, second.getQuests().size());
                    assertEquals(6, destination.lookupAll(".quest-connector").size());
                    return null;
                });
    }

    @Test
    void legendAndPageActionsStayFixedAtMinimumWindowSize() throws Exception {
        onFx(
                () -> {
                    QuestBook book = QuestBook.starterBook();
                    for (int i = 0; i < 20; i++) book.addPage();
                    QuestBookView view = new QuestBookView(book, url -> {}, (p, q) -> {});
                    Scene scene = new Scene(view, 800, 550);
                    scene.getStylesheets()
                            .add(getClass().getResource("/style.css").toExternalForm());
                    view.applyCss();
                    view.layout();
                    PageView map = (PageView) view.lookup(".page");
                    Region legend = (Region) map.lookup(".quest-legend");
                    assertEquals(4, legend.lookupAll(".legend-swatch").size());
                    assertNotNull(((Button) legend.lookup(".legend-info")).getOnAction());
                    assertEquals(12, legend.getLayoutX(), 1);
                    assertEquals(map.getHeight() - 12, legend.getLayoutY() + legend.getHeight(), 1);
                    var location = legend.localToScene(0, 0);
                    map.fireEvent(right(MouseEvent.MOUSE_PRESSED, 100, 100));
                    map.fireEvent(right(MouseEvent.MOUSE_DRAGGED, 170, 150));
                    map.fireEvent(right(MouseEvent.MOUSE_RELEASED, 170, 150));
                    assertEquals(location, legend.localToScene(0, 0));
                    for (boolean edit : new boolean[] {false, true}) {
                        book.setEditMode(edit);
                        view.applyCss();
                        view.layout();
                        for (String label : java.util.List.of("Add Page", "Import Page")) {
                            Button control = button(view, label);
                            assertEquals(edit, control.isVisible());
                            assertEquals(edit, control.isManaged());
                            assertInstanceOf(SidebarView.class, control.getParent());
                            if (edit) assertTrue(control.getHeight() >= 39);
                        }
                    }
                    return null;
                });
    }

    @Test
    void repeatedCanvasAndQuestPopupsReplaceEachOtherAndDismissOnEmptyClick() throws Exception {
        onFx(
                () -> {
                    QuestBook book = QuestBook.starterBook();
                    Page page = book.getPages().getFirst();
                    PageView view = new PageView(page, book, q -> {});
                    Stage owner = new Stage();
                    owner.setOpacity(0);
                    owner.setScene(new Scene(view, 600, 400));
                    owner.show();
                    try {
                        for (Node target :
                                java.util.List.of(view, view, view.lookup(".quest"), view)) {
                            target.fireEvent(
                                    new ContextMenuEvent(
                                            ContextMenuEvent.CONTEXT_MENU_REQUESTED,
                                            25,
                                            25,
                                            owner.getX() + 25,
                                            owner.getY() + 25,
                                            false,
                                            null));
                            assertEquals(
                                    1,
                                    Window.getWindows().stream()
                                            .filter(ContextMenu.class::isInstance)
                                            .count());
                        }
                        book.setEditMode(true);
                        book.setTool(Tool.CREATE);
                        int before = page.getQuests().size();
                        click(view);
                        assertTrue(
                                Window.getWindows().stream()
                                        .noneMatch(ContextMenu.class::isInstance));
                        assertEquals(before, page.getQuests().size());
                        click(view);
                        assertEquals(before + 1, page.getQuests().size());
                    } finally {
                        view.dispose();
                        owner.close();
                    }
                    return null;
                });
    }

    @Test
    void mapTooltipsExplainActionsAndReflectEditMode() throws Exception {
        onFx(
                () -> {
                    QuestBook book = QuestBook.starterBook();
                    QuestBookView view = new QuestBookView(book, url -> {}, (page, quest) -> {});
                    ToggleButton edit =
                            (ToggleButton)
                                    view.lookupAll(".edit-toggle").stream()
                                            .filter(
                                                    node ->
                                                            "Edit book"
                                                                    .equals(
                                                                            node
                                                                                    .getAccessibleText()))
                                            .findFirst()
                                            .orElseThrow();
                    assertTrue(edit.getTooltip().getText().startsWith("Enter edit mode"));
                    edit.fire();
                    assertTrue(edit.getTooltip().getText().startsWith("Exit edit mode"));
                    PageView page = (PageView) view.lookup(".page");
                    for (Tooltip hint :
                            java.util.List.of(
                                    edit.getTooltip(),
                                    mapButton(page, "Focus nearest questline").getTooltip(),
                                    mapButton(page, "Auto-format all questlines on this page")
                                            .getTooltip())) {
                        assertTrue(hint.getStyleClass().contains("quest-tooltip"));
                        assertEquals(250, hint.getShowDelay().toMillis());
                    }
                    assertTrue(
                            mapButton(page, "Focus nearest questline")
                                    .getTooltip()
                                    .getText()
                                    .contains("Auto-position camera"));
                    assertTrue(
                            mapButton(page, "Auto-format all questlines on this page")
                                    .getTooltip()
                                    .getText()
                                    .contains("Auto-format page"));
                    return null;
                });
    }

    @Test
    void sidebarProgressRollsOverAndCarriesExcessExperience() throws Exception {
        onFx(
                () -> {
                    QuestBook book = new QuestBook(new UserProfile("Player", 135));
                    Quest quest = book.addPage().createQuest(0, 0);
                    Reward first = new XP("Finish level", 65, false);
                    quest.addReward(first);
                    quest.addReward(new XP("Bonus", 225, false));
                    quest.complete();
                    var links = new java.util.ArrayList<String>();
                    SidebarView sidebar = new SidebarView(book, page -> {}, links::add);
                    Scene scene = new Scene(sidebar, 200, 550);
                    scene.getStylesheets()
                            .add(getClass().getResource("/style.css").toExternalForm());
                    sidebar.applyCss();
                    sidebar.layout();
                    Label level = (Label) sidebar.lookup(".xp-level");
                    Label progress = (Label) sidebar.lookup(".xp-amount");
                    Label remaining = (Label) sidebar.lookup(".xp-remaining");
                    ProgressBar bar = (ProgressBar) sidebar.lookup(".xp-panel .progress-bar");
                    MenuButton account = (MenuButton) sidebar.lookup(".account-menu");
                    assertEquals(javafx.geometry.Side.TOP, account.getPopupSide());
                    assertEquals(
                            java.util.List.of(
                                    "Account", "Avatar", "Settings", "About the creators"),
                            account.getItems().stream().map(MenuItem::getText).toList());
                    account.getItems().get(0).fire();
                    account.getItems().get(1).fire();
                    account.getItems().get(2).fire();
                    assertTrue(links.isEmpty());
                    account.getItems().get(3).fire();
                    assertEquals(java.util.List.of("https://henrywu.carrd.co/"), links);
                    var bounds = account.localToScene(account.getLayoutBounds());
                    var track = bar.localToScene(bar.getLayoutBounds());
                    assertTrue(bounds.getMinY() > track.getMaxY());
                    assertEquals(track.getMaxX(), bounds.getMaxX(), 1);
                    assertEquals(bounds.getWidth(), bounds.getHeight());
                    assertEquals("Level 2", level.getText());
                    assertEquals("35/100 XP", progress.getText());
                    assertEquals("65 XP to level 3", remaining.getText());
                    assertEquals(0.35, bar.getProgress(), 0.001);
                    assertEquals(
                            bar.getWidth() * 0.35,
                            bar.lookup(".bar").getLayoutBounds().getWidth(),
                            2);
                    quest.claim(first, book.getProfile());
                    assertEquals("Level 3", level.getText());
                    assertEquals("0/100 XP", progress.getText());
                    assertEquals(0, bar.getProgress());
                    quest.claimAll(book.getProfile());
                    assertEquals("Level 5", level.getText());
                    assertEquals("25/100 XP", progress.getText());
                    assertEquals("75 XP to level 6", remaining.getText());
                    assertEquals(0.25, bar.getProgress(), 0.001);
                    return null;
                });
    }

    /** JavaFX lookup matches structural selectors. Inspect the live pseudo-class state directly. */
    private static long highlighted(PageView view, String selector) {
        PseudoClass highlight = PseudoClass.getPseudoClass("highlighted");
        return view.lookupAll(selector).stream()
                .filter(node -> node.getPseudoClassStates().contains(highlight))
                .count();
    }

    @Test
    void emptyCanvasMenuAndHoverKeepQuestsSeparate() throws Exception {
        onFx(
                () -> {
                    QuestBook book = new QuestBook();
                    Page page = book.addPage();
                    Quest a = page.createQuest(10, 10);
                    Quest b = page.createQuest(110, 10);
                    Quest c = page.createQuest(110, 110);
                    Quest d = page.createQuest(210, 60);
                    page.connect(a, b);
                    page.connect(a, c);
                    page.connect(b, d);
                    page.connect(c, d);
                    page.connect(page.createQuest(300, 50), page.createQuest(400, 50));
                    PageView view = new PageView(page, book, q -> fail("Unexpected quest click"));
                    Scene scene = new Scene(view, 600, 400);
                    scene.getStylesheets()
                            .add(getClass().getResource("/style.css").toExternalForm());
                    view.applyCss();
                    view.layout();
                    MenuItem enter = view.canvasMenu().getItems().getFirst();
                    assertEquals("Enter edit mode", enter.getText());
                    enter.fire();
                    assertTrue(book.getEditMode());
                    view.canvasMenu().getItems().getFirst().fire();
                    assertFalse(book.getEditMode());
                    Node marker = view.lookup(".quest");
                    marker.fireEvent(mouse(MouseEvent.MOUSE_ENTERED, 10));
                    assertEquals(1, highlighted(view, ".quest"));
                    view.applyCss();
                    assertNotNull(marker.getEffect());
                    marker.fireEvent(mouse(MouseEvent.MOUSE_EXITED, 10));
                    assertEquals(0, highlighted(view, ".quest"));
                    Line line =
                            view.lookupAll(".connector-target").stream()
                                    .map(Line.class::cast)
                                    .filter(l -> l.getStartX() < 250)
                                    .findFirst()
                                    .orElseThrow();
                    line.fireEvent(mouse(MouseEvent.MOUSE_ENTERED, 50));
                    view.applyCss();
                    assertEquals(4, highlighted(view, ".quest"));
                    assertEquals(4, highlighted(view, ".quest-connector"));
                    assertNotNull(line.getParent().lookup(".quest-connector").getEffect());
                    line.fireEvent(mouse(MouseEvent.MOUSE_EXITED, 50));
                    assertEquals(0, highlighted(view, ".quest"));
                    assertEquals(0, highlighted(view, ".quest-connector"));
                    view.dispose();
                    return null;
                });
    }

    @Test
    void connectorDragPreservesBranchesAcrossZoomAndDeleteMode() throws Exception {
        onFx(
                () -> {
                    QuestBook book = new QuestBook();
                    Page page = book.addPage();
                    Quest a = page.createQuest(10, 10);
                    Quest b = page.createQuest(1020, 10);
                    Quest c = page.createQuest(150, 150);
                    Quest other = page.createQuest(5000, 5000);
                    page.connect(a, b);
                    page.connect(a, c);
                    PageView view = new PageView(page, book, q -> fail("Unexpected quest click"));
                    new Scene(view, 600, 400);
                    view.applyCss();
                    view.layout();
                    Line line =
                            view.lookupAll(".connector-target").stream()
                                    .map(Line.class::cast)
                                    .filter(l -> l.getEndX() > 1000)
                                    .findFirst()
                                    .orElseThrow();
                    Line visible = (Line) line.getParent().lookup(".quest-connector");
                    assertEquals(4, visible.getStrokeWidth());
                    assertFalse(visible.contains(500, 30));
                    assertTrue(line.contains(500, 30));
                    assertFalse(line.contains(500, 32));
                    mapButton(view, "Focus nearest questline").fire();
                    // The 1040-wide component is fitted into 520 screen pixels.
                    assertEquals(8, visible.getStrokeWidth(), 0.001);
                    assertTrue(line.contains(500, 35));
                    assertFalse(line.contains(500, 39));
                    line.fireEvent(mouse(MouseEvent.MOUSE_PRESSED, 100, 100));
                    line.fireEvent(mouse(MouseEvent.MOUSE_DRAGGED, 110, 110));
                    line.fireEvent(mouse(MouseEvent.MOUSE_DRAGGED, 140, 120));
                    line.fireEvent(mouse(MouseEvent.MOUSE_RELEASED, 140, 120));
                    assertEquals(90, a.getX(), 0.001);
                    assertEquals(50, a.getY(), 0.001);
                    assertEquals(1100, b.getX(), 0.001);
                    assertEquals(230, c.getX(), 0.001);
                    assertEquals(190, c.getY(), 0.001);
                    assertEquals(5000, other.getX());
                    assertEquals(5000, other.getY());
                    view.resetPan();
                    book.setEditMode(true);
                    book.setTool(Tool.DELETE);
                    line.fireEvent(mouse(MouseEvent.MOUSE_PRESSED, 100, 100));
                    line.fireEvent(mouse(MouseEvent.MOUSE_DRAGGED, 60, 80));
                    line.fireEvent(mouse(MouseEvent.MOUSE_RELEASED, 60, 80));
                    assertEquals(50, a.getX(), 0.001);
                    assertEquals(1060, b.getX(), 0.001);
                    assertEquals(190, c.getX(), 0.001);
                    assertTrue(b.getPrereqs().contains(a));
                    click(line);
                    assertTrue(b.getPrereqs().isEmpty());
                    assertTrue(c.getPrereqs().contains(a));
                    view.dispose();
                    return null;
                });
    }

    @Test
    void menuAndDetailsRespectPartialClaims() throws Exception {
        onFx(
                () -> {
                    QuestBook book = new QuestBook();
                    Page page = book.addPage();
                    Quest q = page.createQuest(10, 10);
                    q.addReward(new XP("Bonus", 10, false));
                    q.addReward(new Reward("Break"));
                    StackPane root = new StackPane();
                    new Scene(root, 900, 600);
                    QuestDetailView panel = new QuestDetailView(root, page, q, book, () -> {});
                    root.getChildren().add(panel);
                    PageView map = new PageView(page, book, ignored -> {});
                    assertNotNull(map.lookup(".quest").getOnContextMenuRequested());
                    QuestMenu menu = new QuestMenu(q, book.getProfile(), () -> {});
                    assertTrue(item(menu, "Claim all rewards").isDisable());
                    item(menu, "Complete quest").fire();
                    button(panel, "Undo completion").fire();
                    assertFalse(q.isCompleted());
                    button(panel, "Complete quest").fire();
                    menu = new QuestMenu(q, book.getProfile(), () -> {});
                    item(menu, "Undo completion").fire();
                    assertFalse(q.isCompleted());
                    q.complete();
                    menu = new QuestMenu(q, book.getProfile(), () -> {});
                    Menu choices = (Menu) item(menu, "Claim a reward");
                    choices.getItems().getFirst().fire();
                    assertEquals(10, book.getProfile().getTotalXP());
                    assertTrue(button(panel, "Undo completion").isDisabled());
                    menu = new QuestMenu(q, book.getProfile(), () -> {});
                    assertTrue(item(menu, "Undo completion").isDisable());
                    item(menu, "Claim reward").fire();
                    assertEquals(QuestState.CLAIMED, q.stateProperty().get());
                    map.dispose();
                    return null;
                });
    }

    private static MenuItem item(QuestMenu menu, String label) {
        return menu.getItems().stream()
                .filter(i -> label.equals(i.getText()))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void checklistIsReversibleOnlyInDetailsAndBeforeClaims() throws Exception {
        onFx(
                () -> {
                    QuestBook book = new QuestBook();
                    Page page = book.addPage();
                    Quest q = page.createQuest(10, 10);
                    Subtask task = new Subtask("Read");
                    q.addSubtask(task);
                    q.addReward(new Reward("Break"));
                    StackPane root = new StackPane();
                    new Scene(root, 900, 600);
                    QuestDetailView panel = new QuestDetailView(root, page, q, book, () -> {});
                    root.getChildren().add(panel);
                    root.applyCss();
                    root.layout();
                    for (MenuItem action :
                            new QuestMenu(q, book.getProfile(), () -> {}).getItems()) {
                        assertNotEquals("Complete quest", action.getText());
                        assertNotEquals("Read", action.getText());
                    }
                    CheckBox box =
                            panel.lookupAll(".check-box").stream()
                                    .map(CheckBox.class::cast)
                                    .filter(c -> !c.isDisabled())
                                    .findFirst()
                                    .orElseThrow();
                    box.fire();
                    assertTrue(q.isCompleted());
                    box.fire();
                    assertFalse(q.isCompleted());
                    box.fire();
                    QuestMenu menu = new QuestMenu(q, book.getProfile(), () -> {});
                    assertTrue(
                            menu.getItems().stream()
                                    .noneMatch(i -> "Undo completion".equals(i.getText())));
                    item(menu, "Claim reward").fire();
                    assertTrue(box.isDisabled());
                    assertTrue(task.getCompleted());
                    return null;
                });
    }

    /** Exercise the actual controls, including the transform used for later edits. */
    @Test
    void mapControlsStayFixedAndWorkInBothModes() throws Exception {
        onFx(
                () -> {
                    QuestBook book = new QuestBook();
                    Page page = book.addPage();
                    Quest other = book.addPage().createQuest(17, 32);
                    PageView view = new PageView(page, book, q -> {});
                    new Scene(view, 600, 400);
                    view.applyCss();
                    view.layout();
                    Button focus = mapButton(view, "Focus nearest questline");
                    Button format = mapButton(view, "Auto-format all questlines on this page");
                    assertTrue(focus.isDisabled());
                    assertTrue(format.isDisabled());
                    var corner = format.localToScene(40, 40);
                    assertEquals(588, corner.getX(), 1);
                    assertEquals(388, corner.getY(), 1);
                    Quest a = page.createQuest(290, 180);
                    Quest b = page.createQuest(1290, 180);
                    page.connect(a, b);
                    page.createQuest(-2000, -1000);
                    view.layout();
                    BookData before = BookData.capture(book);
                    focus.fire();
                    Node marker = view.lookup(".quest");
                    assertEquals(before, BookData.capture(book));
                    assertEquals(40, marker.localToScene(0, 0).getX(), 0.01);
                    assertEquals(200, marker.localToScene(15, 15).getY(), 0.01);
                    assertEquals(corner, format.localToScene(40, 40));
                    assertEquals(
                            290,
                            view.boundedPosition(40, marker.localToScene(0, 0).getY()).getX(),
                            0.01);
                    var origin = marker.getParent().localToScene(0, 0);
                    var reference = marker.getParent().localToScene(100, 100);
                    format.fire();
                    assertEquals(origin, marker.getParent().localToScene(0, 0));
                    assertEquals(reference, marker.getParent().localToScene(100, 100));
                    assertEquals(90, b.getX() - a.getX());
                    assertEquals(90, b.getY() - a.getY());
                    assertEquals(17, other.getX());
                    assertEquals(32, other.getY());
                    book.setEditMode(true);
                    b.xProperty().set(5000);
                    format.fire();
                    assertEquals(90, b.getX() - a.getX());
                    focus.fire();
                    assertEquals(corner, format.localToScene(40, 40));
                    view.dispose();
                    return null;
                });
    }

    private static Button mapButton(PageView view, String label) {
        return view.lookupAll(".button").stream()
                .filter(n -> label.equals(n.getAccessibleText()))
                .map(Button.class::cast)
                .findFirst()
                .orElseThrow();
    }

    @Test
    void nextQuestFollowsOnlyUnambiguousOutgoingEdges() throws Exception {
        onFx(
                () -> {
                    QuestBook book = new QuestBook();
                    Page page = book.addPage();
                    Quest first = page.createQuest(0, 0);
                    Quest middle = page.createQuest(50, 0);
                    Quest last = page.createQuest(100, 0);
                    middle.nameProperty().set("Middle");
                    last.nameProperty().set("Last");
                    page.connect(first, middle);
                    page.connect(middle, last);
                    StackPane root = new StackPane();
                    new Scene(root, 900, 600);
                    QuestDetailView panel =
                            new QuestDetailView(
                                    root, page, first, book, () -> root.getChildren().clear());
                    root.getChildren().add(panel);
                    button(panel, "Next quest").fire();
                    assertEquals("Middle", ((Label) panel.lookup(".detail-name")).getText());
                    assertTrue(button(panel, "Complete quest").isDisabled());
                    button(panel, "Previous quest").fire();
                    assertEquals(first.getName(), ((Label) panel.lookup(".detail-name")).getText());
                    button(panel, "Next quest").fire();
                    assertFalse(first.isCompleted());
                    button(panel, "Next quest").fire();
                    assertEquals("Last", ((Label) panel.lookup(".detail-name")).getText());
                    assertNoNextButton(panel);
                    button(panel, "X").fire();
                    assertTrue(root.getChildren().isEmpty());

                    page.connect(first, last);
                    assertFalse(page.previousQuest(last).isPresent());
                    assertFalse(page.previousQuest(first).isPresent());
                    assertNoNextButton(new QuestDetailView(root, page, first, book, () -> {}));
                    book.setEditMode(true);
                    assertNoNextButton(new QuestDetailView(root, page, middle, book, () -> {}));
                    return null;
                });
    }

    private static void assertNoNextButton(Parent panel) {
        assertFalse(
                panel.lookupAll(".button").stream()
                        .anyMatch(
                                node ->
                                        node instanceof Button b
                                                && "Next quest".equals(b.getText())));
    }

    @Test
    void rewardlessQuestTurnsGreenWithoutOfferingClaim() throws Exception {
        onFx(
                () -> {
                    QuestBook book = QuestBook.starterBook();
                    Page page = book.getPages().getFirst();
                    Quest first = page.getQuests().getFirst();
                    StackPane root = new StackPane();
                    Scene scene = new Scene(root, 900, 600);
                    scene.getStylesheets()
                            .add(getClass().getResource("/style.css").toExternalForm());
                    PageView map = new PageView(page, book, q -> {});
                    QuestDetailView panel = new QuestDetailView(root, page, first, book, () -> {});
                    root.getChildren().addAll(map, panel);
                    root.applyCss();
                    root.layout();
                    assertNull(panel.lookup(".reward-box"));
                    button(panel, "Complete quest").fire();
                    root.applyCss();
                    Region green = (Region) map.lookup(".quest:claimed");
                    assertNotNull(green);
                    assertEquals(
                            javafx.scene.paint.Color.GREEN,
                            green.getBackground().getFills().getFirst().getFill());
                    assertNull(panel.lookup(".reward-box"));
                    book.setEditMode(true);
                    QuestDetailView editor = new QuestDetailView(root, page, first, book, () -> {});
                    assertTrue(button(editor, "Add reward").isVisible());
                    map.dispose();
                    return null;
                });
    }

    @Test
    void onlyVisitedPagesAreCachedAndDeletionEvictsThem() throws Exception {
        onFx(
                () -> {
                    QuestBook book = new QuestBook();
                    for (int i = 0; i < 100; i++) book.addPage().setName("Page " + i);
                    QuestBookView view = new QuestBookView(book, url -> {}, (page, q) -> {});
                    new Scene(view, 900, 600);
                    view.applyCss();
                    assertEquals(1, view.cachedPageCount());
                    button(view, "Page 1").fire();
                    assertEquals(2, view.cachedPageCount());
                    book.removePage(book.getPages().get(1));
                    assertEquals(1, view.cachedPageCount());
                    for (int i = 0; i < 10; i++) {
                        Page temporary = book.addPage();
                        temporary.createQuest(10, 10);
                        book.removePage(temporary);
                    }
                    assertEquals(1, view.cachedPageCount());
                    return null;
                });
    }

    @BeforeAll
    static void init() {
        Platform.startup(() -> Platform.setImplicitExit(false));
    }

    @AfterAll
    static void finish() {
        Platform.exit();
    }

    private static void onFx(Callable<Void> test) throws Exception {
        FutureTask<Void> result = new FutureTask<>(test);
        Platform.runLater(result);
        result.get(15, TimeUnit.SECONDS);
    }

    private static MouseEvent mouse(javafx.event.EventType<MouseEvent> type, double x) {
        return mouse(type, x, 10);
    }

    private static MouseEvent mouse(javafx.event.EventType<MouseEvent> type, double x, double y) {
        return new MouseEvent(
                type,
                x,
                y,
                x,
                y,
                MouseButton.PRIMARY,
                1,
                false,
                false,
                false,
                false,
                true,
                false,
                false,
                false,
                false,
                false,
                null);
    }

    private static MouseEvent right(javafx.event.EventType<MouseEvent> type, double x, double y) {
        return new MouseEvent(
                type,
                x,
                y,
                x,
                y,
                MouseButton.SECONDARY,
                1,
                false,
                false,
                false,
                false,
                false,
                false,
                type != MouseEvent.MOUSE_RELEASED,
                false,
                false,
                false,
                null);
    }

    private static void click(Node node) {
        node.fireEvent(mouse(MouseEvent.MOUSE_PRESSED, 10));
        node.fireEvent(mouse(MouseEvent.MOUSE_RELEASED, 10));
    }

    @Test
    void panInBothModesPreservesMapAndConvertsEditorCoordinates() throws Exception {
        onFx(
                () -> {
                    QuestBook book = new QuestBook();
                    Page page = book.addPage();
                    Quest a = page.createQuest(50, 60);
                    Quest b = page.createQuest(150, 80);
                    page.connect(a, b);
                    PageView view = new PageView(page, book, q -> fail("Dragging opened a quest"));
                    new Scene(view, 300, 200);
                    view.applyCss();
                    view.layout();
                    Node first = view.lookup(".quest");
                    Node line = view.lookup(".quest-connector");
                    assertNotNull(line);
                    BookData before = BookData.capture(book);
                    view.fireEvent(right(MouseEvent.MOUSE_PRESSED, 100, 100));
                    view.fireEvent(right(MouseEvent.MOUSE_DRAGGED, 130, 80));
                    view.fireEvent(right(MouseEvent.MOUSE_RELEASED, 130, 80));
                    assertEquals(80, first.localToScene(0, 0).getX());
                    assertEquals(40, first.localToScene(0, 0).getY());
                    assertEquals(first.localToScene(15, 15), line.localToScene(65, 75));
                    book.setEditMode(true);
                    book.setTool(Tool.CREATE);
                    view.fireEvent(right(MouseEvent.MOUSE_PRESSED, 10, 10));
                    view.fireEvent(right(MouseEvent.MOUSE_DRAGGED, 80, 80));
                    view.fireEvent(right(MouseEvent.MOUSE_RELEASED, 80, 80));
                    assertEquals(before, BookData.capture(book));
                    assertEquals(150, first.localToScene(0, 0).getX());
                    assertEquals(110, first.localToScene(0, 0).getY());
                    click(view);
                    Quest created = page.getQuests().getLast();
                    assertEquals(-90, created.getX());
                    assertEquals(-40, created.getY());
                    book.setTool(Tool.NORMAL);
                    first.fireEvent(mouse(MouseEvent.MOUSE_PRESSED, 150, 110));
                    first.fireEvent(mouse(MouseEvent.MOUSE_DRAGGED, 180, 130));
                    first.fireEvent(mouse(MouseEvent.MOUSE_RELEASED, 180, 130));
                    assertEquals(80, a.getX());
                    assertEquals(80, a.getY());
                    view.resetPan();
                    assertEquals(80, first.localToScene(0, 0).getX());
                    view.dispose();
                    return null;
                });
    }

    @Test
    void cancelsDeletedSourceAndTracksEdges() throws Exception {
        onFx(
                () -> {
                    QuestBook book = new QuestBook();
                    Page p = book.addPage();
                    Quest a = p.createQuest(10, 10), b = p.createQuest(80, 10);
                    PageView view = new PageView(p, book, q -> {});
                    view.resize(300, 200);
                    var markers = view.lookupAll(".quest").stream().toList();
                    Node first = markers.get(0), second = markers.get(1);
                    first.fireEvent(mouse(MouseEvent.MOUSE_PRESSED, 10));
                    first.fireEvent(mouse(MouseEvent.MOUSE_DRAGGED, 800));
                    first.fireEvent(mouse(MouseEvent.MOUSE_RELEASED, 800));
                    assertEquals(270, a.getX());
                    book.setEditMode(true);
                    first.fireEvent(mouse(MouseEvent.MOUSE_PRESSED, 10));
                    first.fireEvent(mouse(MouseEvent.MOUSE_DRAGGED, -500));
                    first.fireEvent(mouse(MouseEvent.MOUSE_RELEASED, -500));
                    assertEquals(0, a.getX());
                    book.setTool(Tool.CONNECT);
                    click(first);
                    click(second);
                    assertEquals(1, view.lookupAll(".quest-connector").size());
                    click(first);
                    book.setTool(Tool.DELETE);
                    click(first);
                    book.setTool(Tool.CONNECT);
                    click(second);
                    assertTrue(b.getPrereqs().isEmpty());
                    assertTrue(second.getStyleClass().contains("connect-pending"));
                    assertNull(view.lookup(".quest-connector"));
                    assertNull(view.lookup(".connector-target"));
                    book.setEditMode(false);
                    assertFalse(second.getStyleClass().contains("connect-pending"));
                    view.dispose();
                    return null;
                });
    }

    @Test
    void detailAndShutdownSave(@TempDir Path dir) throws Exception {
        onFx(
                () -> {
                    QuestBook book = new QuestBook();
                    Quest q = book.addPage().createQuest(0, 0);
                    q.addReward(new XP("First", 10, false));
                    q.addReward(new XP("Second", 20, false));
                    StackPane root = new StackPane();
                    new Scene(root, 900, 600);
                    QuestDetailView panel =
                            new QuestDetailView(
                                    root, book.getPages().getFirst(), q, book, () -> {});
                    root.getChildren().add(panel);
                    root.applyCss();
                    root.layout();
                    JsonPersistence store = new JsonPersistence(dir.resolve("test.json"));
                    try (Autosave writer = new Autosave(book, store, s -> fail(s))) {
                        writer.start();
                        writer.flush();
                        button(panel, "Complete quest").fire();
                        ((CheckBox) panel.lookup(".check-box")).fire();
                        button(panel, "Claim all rewards").fire();
                        writer.flush();
                    }
                    assertEquals(30, store.load().orElseThrow().getProfile().getTotalXP());
                    return null;
                });
    }

    private static Button topRightExit(QuestBookView view) {
        Button exit = (Button) view.getCenter().lookup(".account-exit");
        assertTrue(exit.getText().isEmpty());
        assertNotNull(exit.getGraphic());
        assertTrue(exit.getLayoutY() < 32);
        assertTrue(
                exit.getBoundsInParent().getMaxX()
                        > view.getCenter().getLayoutBounds().getWidth() - 32);
        return exit;
    }

    private static Button button(Parent root, String label) {
        return root.lookupAll(".button").stream()
                .filter(Button.class::isInstance)
                .map(Button.class::cast)
                .filter(b -> label.equals(b.getText()))
                .findFirst()
                .orElseThrow();
    }
}
