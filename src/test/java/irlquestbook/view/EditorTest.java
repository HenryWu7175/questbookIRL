package irlquestbook.view;

import static org.junit.jupiter.api.Assertions.*;

import irlquestbook.model.*;
import irlquestbook.service.*;

import javafx.application.Platform;
import javafx.scene.*;
import javafx.scene.control.*;
import javafx.scene.input.*;
import javafx.scene.layout.*;
import javafx.scene.shape.Line;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.*;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.concurrent.*;

/** Exercises real JavaFX scene nodes without showing windows. Requires a desktop toolkit. */
@EnabledOnOs(OS.WINDOWS)
class EditorTest {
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
                    QuestDetailView panel = new QuestDetailView(root, first, book, () -> {});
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
                    QuestDetailView editor = new QuestDetailView(root, first, book, () -> {});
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
                    QuestBookView view = new QuestBookView(book, q -> {});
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
        return new MouseEvent(
                type,
                x,
                10,
                x,
                10,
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

    private static void click(Node node) {
        node.fireEvent(mouse(MouseEvent.MOUSE_PRESSED, 10));
        node.fireEvent(mouse(MouseEvent.MOUSE_RELEASED, 10));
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
                    Node first = view.getChildren().get(1), second = view.getChildren().get(2);
                    first.fireEvent(mouse(MouseEvent.MOUSE_PRESSED, 10));
                    first.fireEvent(mouse(MouseEvent.MOUSE_DRAGGED, 800));
                    first.fireEvent(mouse(MouseEvent.MOUSE_RELEASED, 800));
                    assertEquals(10, a.getX());
                    book.setEditMode(true);
                    first.fireEvent(mouse(MouseEvent.MOUSE_PRESSED, 10));
                    first.fireEvent(mouse(MouseEvent.MOUSE_DRAGGED, 800));
                    first.fireEvent(mouse(MouseEvent.MOUSE_RELEASED, 800));
                    assertEquals(270, a.getX());
                    book.setTool(Tool.CONNECT);
                    click(first);
                    click(second);
                    assertEquals(
                            1, view.getChildren().stream().filter(Line.class::isInstance).count());
                    click(first);
                    book.setTool(Tool.DELETE);
                    click(first);
                    book.setTool(Tool.CONNECT);
                    click(second);
                    assertTrue(b.getPrereqs().isEmpty());
                    assertTrue(second.getStyleClass().contains("connect-pending"));
                    assertFalse(view.getChildren().stream().anyMatch(Line.class::isInstance));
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
                    QuestDetailView panel = new QuestDetailView(root, q, book, () -> {});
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

    private static Button button(Parent root, String label) {
        return root.lookupAll(".button").stream()
                .filter(Button.class::isInstance)
                .map(Button.class::cast)
                .filter(b -> label.equals(b.getText()))
                .findFirst()
                .orElseThrow();
    }
}
