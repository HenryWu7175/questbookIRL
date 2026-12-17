package irlquestbook.service;

import com.google.gson.*;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import irlquestbook.model.QuestBook;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.*;
import java.util.Optional;

/** UTF-8 store. An absent file permits first-run creation, an unreadable file does not. */
public final class JsonPersistence implements PageRepository {
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    private final Path file;
    private final Replace replace;

    /** Injectable commit operation for testing interrupted writes. */
    @FunctionalInterface
    interface Replace {
        void move(Path source, Path target) throws IOException;
    }

    public JsonPersistence(Path file) {
        this(
                file,
                (source, target) ->
                        Files.move(
                                source,
                                target,
                                StandardCopyOption.ATOMIC_MOVE,
                                StandardCopyOption.REPLACE_EXISTING));
    }

    JsonPersistence(Path file, Replace replace) {
        this.file = file.toAbsolutePath();
        this.replace = replace;
    }

    /**
     * Lock a stable sibling because an atomic save replaces the data file itself. Closing the
     * returned channel releases the operating system lock, even after a crash.
     */
    public FileChannel lock() throws IOException {
        Files.createDirectories(file.getParent());
        Path sibling = file.resolveSibling(file.getFileName() + ".lock");
        FileChannel channel =
                FileChannel.open(sibling, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        try {
            if (channel.tryLock() == null) throw new IOException("Book already open");
            return channel;
        } catch (OverlappingFileLockException busy) {
            channel.close();
            throw new IOException("Book already open", busy);
        } catch (IOException failure) {
            channel.close();
            throw failure;
        }
    }

    private static BookData read(Path source) throws IOException {
        try (JsonReader input = new JsonReader(Files.newBufferedReader(source))) {
            BookData data = JSON.getAdapter(BookData.class).read(input);
            if (data == null || input.peek() != JsonToken.END_DOCUMENT) {
                throw new IOException("Expected exactly one book in " + source);
            }
            return data;
        } catch (RuntimeException invalid) {
            throw new IOException("Invalid save at " + source, invalid);
        }
    }

    /** A missing source permits first run. A missing backup or staging file must abort startup. */
    @Override
    public Optional<QuestBook> load() throws IOException {
        BookData data;
        try {
            data = read(file);
        } catch (NoSuchFileException missing) {
            if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)) throw missing;
            return Optional.empty();
        }
        try {
            QuestBook restored = data.restore();
            if (data.version() < BookData.VERSION) migrate(data.version(), restored);
            return Optional.of(restored);
        } catch (RuntimeException invalid) {
            throw new IOException("Invalid save at " + file, invalid);
        }
    }

    /** Keep the original bytes and validate the staged graph before committing a migration. */
    private void migrate(int version, QuestBook restored) throws IOException {
        Path backup =
                file.resolveSibling(
                        file.getFileName()
                                + ".v"
                                + version
                                + "-"
                                + java.util.UUID.randomUUID()
                                + ".bak");
        Files.copy(file, backup);
        if (Files.mismatch(file, backup) != -1)
            throw new IOException("Could not verify backup " + backup);
        BookData upgraded = BookData.capture(restored);
        Path staged = Files.createTempFile(file.getParent(), "migration-", ".tmp");
        try {
            Files.writeString(staged, JSON.toJson(upgraded));
            if (!BookData.capture(read(staged).restore()).equals(upgraded))
                throw new IOException("Migration verification failed");
            replace.move(staged, file);
        } finally {
            Files.deleteIfExists(staged);
        }
    }

    /**
     * A same-directory temporary file keeps the last good save intact if writing or replacement
     * fails.
     */
    public void save(BookData data) throws IOException {
        writeJson(data);
    }

    /** Page exports use the same temporary-file replacement as the main save. */
    void writeJson(Object data) throws IOException {
        Files.createDirectories(file.getParent());
        Path temp = Files.createTempFile(file.getParent(), "questbook-", ".tmp");
        try {
            Files.writeString(temp, JSON.toJson(data));
            replace.move(temp, file);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
