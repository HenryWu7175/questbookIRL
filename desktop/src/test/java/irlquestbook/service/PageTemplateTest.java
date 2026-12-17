package irlquestbook.service;

import static org.junit.jupiter.api.Assertions.*;

import irlquestbook.model.*;
import irlquestbook.shared.Limits;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.*;
import java.util.List;

/** Verify that imports and clipboard operations create isolated graphs with fresh identities. */
class PageTemplateTest {
    @TempDir Path dir;

    @Test
    void importBoundsBytesBeforeParsing() throws IOException {
        assertEquals(5_000_000, Limits.MAX_BYTES);
        Path file = dir.resolve("size.json");
        String page = "{\"name\":\"demo\",\"quests\":[]}";
        Files.writeString(file, page + " ".repeat(Limits.MAX_BYTES - page.length()));
        assertEquals("demo", PageTemplate.read(file).getFirst().name());
        Files.writeString(file, " ", StandardOpenOption.APPEND);
        assertTrue(
                assertThrows(IOException.class, () -> PageTemplate.read(file))
                        .getMessage()
                        .contains("5 MB"));
    }

    @Test
    void nestingIncludesUnknownFieldsButIgnoresBracketsInText() throws IOException {
        assertEquals(32, Limits.MAX_DEPTH);
        Path file = dir.resolve("depth.json");
        String prefix = "{\"name\":\"[[[\",\"quests\":[],\"other\":";
        int depth = Limits.MAX_DEPTH - 1;
        Files.writeString(file, prefix + "[".repeat(depth) + "]".repeat(depth) + "}");
        assertEquals("[[[", PageTemplate.read(file).getFirst().name());
        Files.writeString(file, prefix + "[".repeat(depth + 1) + "]".repeat(depth + 1) + "}");
        assertTrue(
                assertThrows(IOException.class, () -> PageTemplate.read(file))
                        .getMessage()
                        .contains("nesting"));
    }

    @Test
    void bookPageLimitIsIndependentOfPlayerExperience() throws IOException {
        QuestBook book = new QuestBook(new UserProfile("Player", 200_000));
        for (int i = 0; i < 100; i++) book.addPage();
        Path file = dir.resolve("pages.json");
        JsonPersistence store = new JsonPersistence(file);
        store.save(BookData.capture(book));
        assertEquals(100, PageTemplate.read(file).size());
        book.addPage();
        store.save(BookData.capture(book));
        assertTrue(
                assertThrows(IOException.class, () -> PageTemplate.read(file))
                        .getMessage()
                        .contains("100 pages"));
        assertEquals(101, store.load().orElseThrow().getPages().size());
    }

    @Test
    void onlyLegacyRestoreCanExceedQuestLimits() throws IOException {
        QuestBook book = new QuestBook();
        Page page = book.addPage();
        Quest q = page.createQuest(0, 0);
        for (int i = 0; i < 50; i++) {
            assertTrue(page.connect(page.createQuest(i, 1), q));
            q.addSubtask(new Subtask("First"));
            q.addSubtask(new Subtask("Second"));
            q.addReward(new XP("Bonus", 100_000, false));
        }
        Quest extra = page.createQuest(0, 1);
        assertFalse(page.connect(extra, q));
        assertThrows(IllegalStateException.class, () -> q.addSubtask(new Subtask("Extra")));
        assertThrows(IllegalStateException.class, () -> q.addReward(new Reward("Extra")));
        assertThrows(IllegalArgumentException.class, () -> new XP("Extra", 100_001, false));
        Path file = dir.resolve("limits.json");
        JsonPersistence store = new JsonPersistence(file);
        store.save(BookData.capture(book));
        Quest restored = PageTemplate.read(file).getFirst().createPage().getQuests().getFirst();
        assertEquals(50, restored.getPrereqs().size());
        assertEquals(100, restored.getSubtasks().size());
        assertEquals(50, restored.getRewards().size());
        assertTrue(page.restoreConnection(extra, q));
        rejectLegacyCopy(book, file, "prerequisites");
        page.disconnect(extra, q);
        Subtask task = new Subtask("Extra");
        q.restoreSubtask(task);
        rejectLegacyCopy(book, file, "subtasks");
        q.removeSubtask(task);
        Reward bonus = XP.restore("Extra", 100_001, false);
        q.restoreReward(bonus);
        rejectLegacyCopy(book, file, "rewards");
        q.removeReward(q.getRewards().getFirst());
        rejectLegacyCopy(book, file, "XP");
        q.removeReward(bonus);
        q.nameProperty().set("x".repeat(151));
        rejectLegacyCopy(book, file, "150");
    }

    private void rejectLegacyCopy(QuestBook book, Path file, String reason) throws IOException {
        JsonPersistence store = new JsonPersistence(file);
        store.save(BookData.capture(book));
        assertTrue(
                assertThrows(IOException.class, () -> PageTemplate.read(file))
                        .getMessage()
                        .contains(reason));
        Page old = store.load().orElseThrow().getPages().getFirst();
        Page target = new Page();
        PageTemplate copy = PageTemplate.copy("Copy", old.getQuests());
        assertThrows(IllegalArgumentException.class, () -> copy.paste(target, 0, 0));
        assertTrue(target.getQuests().isEmpty());
    }

    @Test
    void importedNamesAndDescriptionsUseEditorLimits() throws IOException {
        Path file = dir.resolve("text.json");
        Page page = new Page();
        Quest q = page.createQuest(0, 0);
        q.descriptionProperty().set("x".repeat(Limits.MAX_DESCRIPTION));
        String title = "a".repeat(Limits.MAX_NAME);
        PageTemplate.copy(title, page.getQuests()).write(file);
        assertEquals(title, PageTemplate.read(file).getFirst().name());
        PageTemplate.copy(title + "a", page.getQuests()).write(file);
        assertThrows(IOException.class, () -> PageTemplate.read(file));
        q.descriptionProperty().set("x".repeat(Limits.MAX_DESCRIPTION + 1));
        PageTemplate.copy(title, page.getQuests()).write(file);
        assertThrows(IOException.class, () -> PageTemplate.read(file));
    }

    @Test
    void questLimitsRejectTheWholePasteAndStopOversizedImportsBeforeRestore() throws IOException {
        Page page = new Page();
        page.createQuest(1, 1);
        page.createQuest(2, 2);
        PageTemplate pair = PageTemplate.copy("Pair", page.getQuests());
        while (page.getQuests().size() < Limits.MAX_QUESTS - 1) page.createQuest(0, 0);
        assertThrows(IllegalArgumentException.class, () -> pair.paste(page, 0, 0));
        assertEquals(Limits.MAX_QUESTS - 1, page.getQuests().size());
        page.createQuest(0, 0);
        assertThrows(IllegalStateException.class, () -> page.createQuest(0, 0));
        Path file = dir.resolve("many.json");
        String full = "{\"quests\":[" + "{},".repeat(Limits.MAX_QUESTS - 1) + "{}]}";
        Files.writeString(file, full.replace("]}", ",{}]}"));
        assertTrue(
                assertThrows(IOException.class, () -> PageTemplate.read(file))
                        .getMessage()
                        .contains("1000"));
        Files.writeString(file, "{\"pages\":[" + (full + ",").repeat(5) + full + "]}");
        assertTrue(
                assertThrows(IOException.class, () -> PageTemplate.read(file))
                        .getMessage()
                        .contains("5000"));
    }

    @Test
    void templateRoundTripResetsProgressAndRemapsSharedParents() throws IOException {
        QuestBook book = new QuestBook(new UserProfile("Private player", 123));
        Page page = book.addPage();
        page.setName("Reading");
        Quest a = page.createQuest(-30, 5),
                b = page.createQuest(120, 50),
                c = page.createQuest(200, 60);
        page.connect(a, b);
        page.connect(a, c);
        a.addSubtask(new Subtask("Read"));
        a.toggleSubtask(a.getSubtasks().getFirst());
        a.addReward(new XP("Bonus", 25, false));
        a.claimAll(book.getProfile());
        b.complete();
        Path file = dir.resolve("page.json");
        PageTemplate.copy(page.getName(), page.getQuests()).write(file);
        assertFalse(Files.readString(file).contains("Private player"));
        var template = PageTemplate.read(file).getFirst();
        Page copy = template.createPage();
        var quests = copy.getQuests();
        assertEquals("Reading", copy.getName());
        assertEquals(-30, quests.getFirst().getX());
        assertNotEquals(a.getId(), quests.getFirst().getId());
        assertSame(quests.getFirst(), quests.get(1).getPrereqs().getFirst());
        assertSame(quests.getFirst(), quests.get(2).getPrereqs().getFirst());
        assertFalse(quests.getFirst().getSubtasks().getFirst().getCompleted());
        assertFalse(quests.get(1).isManual());
        XP award = assertInstanceOf(XP.class, quests.getFirst().getRewards().getFirst());
        assertEquals(25, award.getXpAmount());
        assertFalse(award.getClaimed());
        book.addPage(copy);
        book.addPage(template.createPage());
        assertEquals(148, book.getProfile().getTotalXP());
        BookData snapshot = BookData.capture(book);
        assertEquals(snapshot, BookData.capture(snapshot.restore()));
    }

    @Test
    void singleQuestPasteOmitsExternalPrerequisitesAndKeepsOriginalText() {
        Page page = new Page();
        Quest a = page.createQuest(10, 20), b = page.createQuest(30, 50);
        page.connect(a, b);
        b.nameProperty().set("Before");
        PageTemplate copy = PageTemplate.copy("One", List.of(b));
        b.nameProperty().set("After");
        copy.paste(page, 50, 60);
        Quest pasted = page.getQuests().getLast();
        assertEquals("Before", pasted.getName());
        assertEquals(80, pasted.getX());
        assertEquals(110, pasted.getY());
        assertTrue(pasted.getPrereqs().isEmpty());
        assertNotEquals(b.getId(), pasted.getId());
    }

    @Test
    void existingBooksOfferEachPageAndRejectBrokenLinks() throws IOException {
        QuestBook book = QuestBook.starterBook();
        book.addPage().setName("Second");
        Path file = dir.resolve("book.json");
        new JsonPersistence(file).save(BookData.capture(book));
        assertEquals(
                List.of("myquests", "Second"),
                PageTemplate.read(file).stream().map(PageTemplate::name).toList());
        String id = book.getPages().getFirst().getQuests().getFirst().getId().toString();
        Files.writeString(
                file,
                Files.readString(file).replaceFirst(id, java.util.UUID.randomUUID().toString()));
        assertThrows(IOException.class, () -> PageTemplate.read(file));
        Files.writeString(file, "{}");
        assertThrows(IOException.class, () -> PageTemplate.read(file));
    }
}
