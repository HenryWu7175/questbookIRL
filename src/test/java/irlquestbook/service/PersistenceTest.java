package irlquestbook.service;

import static org.junit.jupiter.api.Assertions.*;

import irlquestbook.model.*;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.*;

/** Exercises real files in isolated directories, never the user's book. */
class PersistenceTest {
    @Test
    void upgradingAnEmptyDefaultPageAddsExamplesOnlyOnce() throws IOException {
        book.addPage().setName("My Quests");
        Quest existing = book.addPage().createQuest(50, 60);
        BookData snapshot = BookData.capture(book);
        JsonPersistence store = new JsonPersistence(file);
        store.save(new BookData(1, snapshot.username(), snapshot.xp(), snapshot.pages()));
        QuestBook upgraded = store.load().orElseThrow();
        assertEquals(2, upgraded.getPages().size());
        Page starter = upgraded.getPages().getFirst();
        assertEquals(4, starter.getQuests().size());
        assertEquals(
                existing.getId(), upgraded.getPages().getLast().getQuests().getFirst().getId());
        upgraded.removePage(starter);
        store.save(BookData.capture(upgraded));
        assertEquals(1, store.load().orElseThrow().getPages().size());
    }

    @Test
    void aSecondSessionCannotOverwriteProgress() throws IOException {
        JsonPersistence store = new JsonPersistence(file);
        try (var first = store.lock()) {
            assertThrows(IOException.class, store::lock);
        }
        try (var reopened = store.lock()) {
            assertTrue(reopened.isOpen());
        }
    }

    @TempDir Path dir;
    private Path file;
    private final QuestBook book = new QuestBook();

    @BeforeEach
    void prepare() {
        file = dir.resolve("book.json");
    }

    @Test
    void freshStartAndRoundTrip() throws IOException {
        JsonPersistence store = new JsonPersistence(file);
        assertTrue(store.load().isEmpty());
        Page page = book.addPage();
        page.setName("Study");
        book.addPage().setName("Second");
        Quest a = page.createQuest(12, 34),
                b = page.createQuest(56, 78),
                c = page.createQuest(91, 92);
        page.connect(a, b);
        page.connect(a, c);
        a.nameProperty().set("Read");
        a.descriptionProperty().set("Chapter 1");
        a.addSubtask(new Subtask("Read"));
        a.getSubtasks().getFirst().setCompleted(true);
        a.addReward(new XP("Bonus", 50, false));
        a.claimAll(book.getProfile());
        b.complete();
        c.addReward(new Reward("Break"));
        BookData data = BookData.capture(book);
        store.save(data);
        QuestBook restored = store.load().orElseThrow();
        assertEquals(data, BookData.capture(restored));
        var quests = restored.getPages().getFirst().getQuests();
        assertSame(quests.getFirst(), quests.get(1).getPrereqs().getFirst());
        assertSame(quests.getFirst(), quests.get(2).getPrereqs().getFirst());
        quests.getFirst().claimAll(restored.getProfile());
        assertEquals(50, restored.getProfile().getTotalXP());
        quests.getFirst().addSubtask(new Subtask("More"));
        assertEquals(QuestState.LOCKED, quests.get(1).stateProperty().get());
    }

    @Test
    void invalidDataSurvivesFailedLoad() throws IOException {
        for (String raw : new String[] {"{", "null", "{}", "{\"version\":999}", ""}) {
            Files.writeString(file, raw);
            assertThrows(IOException.class, () -> new JsonPersistence(file).load());
            assertEquals(raw, Files.readString(file));
        }
    }

    @Test
    void failedReplacementPreservesGoodSave() throws IOException {
        JsonPersistence store = new JsonPersistence(file);
        store.save(BookData.capture(book));
        String before = Files.readString(file);
        book.addPage();
        JsonPersistence interrupted =
                new JsonPersistence(
                        file,
                        (source, target) -> {
                            throw new IOException("Interrupted");
                        });
        assertThrows(IOException.class, () -> interrupted.save(BookData.capture(book)));
        assertEquals(before, Files.readString(file));
        try (var files = Files.list(dir)) {
            assertEquals(1, files.count());
        }
    }

    @Test
    void invalidLinksAreRejected() throws IOException {
        Page page = book.addPage();
        Quest a = page.createQuest(0, 0), b = page.createQuest(1, 1);
        page.connect(a, b);
        JsonPersistence store = new JsonPersistence(file);
        store.save(BookData.capture(book));
        String raw = Files.readString(file);
        for (String bad :
                new String[] {
                    raw.replace(b.getId().toString(), a.getId().toString()),
                    raw.replaceFirst(a.getId().toString(), java.util.UUID.randomUUID().toString()),
                    raw.replaceFirst(a.getId().toString(), "bad")
                }) {
            Files.writeString(file, bad);
            assertThrows(IOException.class, store::load);
        }
    }
}
