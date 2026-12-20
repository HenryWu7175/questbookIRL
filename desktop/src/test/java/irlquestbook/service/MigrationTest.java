package irlquestbook.service;

import static org.junit.jupiter.api.Assertions.*;

import irlquestbook.model.*;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

class MigrationTest {
    @TempDir Path dir;

    private Path fixture(int version) throws IOException {
        Path path = dir.resolve("book" + version + ".json");
        try (var input = getClass().getResourceAsStream("/saves/v" + version + ".json")) {
            Files.copy(Objects.requireNonNull(input), path);
        }
        return path;
    }

    @Test
    void migrateOnceAndReopenTwice() throws IOException {
        for (int version : List.of(1, 2)) {
            Path file = fixture(version);
            byte[] old = Files.readAllBytes(file);
            var template = PageTemplate.read(file).getFirst();
            assertArrayEquals(old, Files.readAllBytes(file));
            Page copy = template.createPage(), other = template.createPage();
            assertNotEquals(copy.getId(), other.getId());
            Quest qa = copy.getQuests().getFirst(), qb = other.getQuests().getFirst();
            assertNotEquals(
                    qa.getSubtasks().getFirst().getId(), qb.getSubtasks().getFirst().getId());
            assertNotEquals(qa.getRewards().getFirst().getId(), qb.getRewards().getFirst().getId());
            assertFalse(qa.getRewards().getFirst().getClaimed());
            PageRepository repo = new JsonPersistence(file);
            QuestBook migrated = repo.load().orElseThrow();
            BookData snapshot = BookData.capture(migrated);
            assertEquals(3, snapshot.version());
            assertEquals(125, snapshot.xp());
            assertEquals(version == 1 ? 2 : 1, snapshot.pages().size());
            var qs = migrated.getPages().getFirst().getQuests();
            var first = qs.getFirst();
            assertEquals(UUID.fromString("c4a4d35d-cdd8-415a-84f4-423844c258c9"), first.getId());
            assertSame(first, qs.getLast().getPrereqs().getFirst());
            assertTrue(qs.getLast().isManual());
            assertTrue(first.getSubtasks().getFirst().getCompleted());
            assertTrue(first.getRewards().getFirst().getClaimed());
            assertFalse(first.getRewards().getLast().getClaimed());
            assertEquals(25, ((XP) first.getRewards().getFirst()).getXpAmount());
            for (int i = 0; i < 2; i++)
                assertEquals(snapshot, BookData.capture(repo.load().orElseThrow()));
            assertEquals(snapshot.pages().size(), PageTemplate.read(file).size());
            try (var backups =
                    Files.newDirectoryStream(dir, file.getFileName() + ".v" + version + "-*.bak")) {
                var it = backups.iterator();
                assertArrayEquals(old, Files.readAllBytes(it.next()));
                assertFalse(it.hasNext());
            }
        }
    }

    @Test
    void failedMigrationLeavesRecoverableOriginal() throws IOException {
        Path path = fixture(2);
        byte[] old = Files.readAllBytes(path);
        JsonPersistence broken =
                new JsonPersistence(
                        path,
                        (temp, dest) -> {
                            throw new NoSuchFileException("staging failed");
                        });
        assertThrows(IOException.class, broken::load);
        assertArrayEquals(old, Files.readAllBytes(path));
        try (var backups = Files.newDirectoryStream(dir, "*.bak")) {
            assertArrayEquals(old, Files.readAllBytes(backups.iterator().next()));
        }
        assertTrue(new JsonPersistence(path).load().isPresent());
    }

    @Test
    void invalidLegacyGraphAndInvalidV3IdentifiersCannotOverwriteTheFile() throws IOException {
        Path file = fixture(2);
        JsonPersistence store = new JsonPersistence(file);
        String legacy = Files.readString(file);
        store.load();
        String v3 = Files.readString(file);
        var page = store.load().orElseThrow().getPages().getFirst();
        var task = page.getQuests().getFirst().getSubtasks().getFirst();
        for (String bad :
                List.of(
                        legacy.replaceFirst("258c9", "258cb"),
                        v3.replace(task.getId().toString(), page.getId().toString()),
                        v3.replace("\"" + task.getId() + "\"", "null"))) {
            Files.writeString(file, bad);
            assertThrows(IOException.class, store::load);
            assertThrows(IOException.class, () -> PageTemplate.read(file));
            assertEquals(bad, Files.readString(file));
        }
    }
}
