package irlquestbook.service;

import irlquestbook.model.QuestBook;

import javafx.animation.*;
import javafx.util.Duration;

import java.io.IOException;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Samples the model on the FX thread, coalescing edits while a disk write is in progress. */
public final class Autosave implements AutoCloseable {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final JsonPersistence store;
    private final QuestBook book;
    private final Consumer<String> report;
    private final Timeline timer;
    private Future<?> pending;
    private BookData submitted;
    private boolean warned;

    public Autosave(QuestBook book, JsonPersistence store, Consumer<String> report) {
        this.book = book;
        this.store = store;
        this.report = report;
        timer = new Timeline(new KeyFrame(Duration.seconds(2), event -> tick()));
        timer.setCycleCount(Animation.INDEFINITE);
    }

    public void start() {
        timer.play();
    }

    /** Report a failure once per outage and retry the latest snapshot on subsequent ticks. */
    private void tick() {
        if (pending != null && !pending.isDone()) return;
        try {
            if (pending != null) {
                awaitWrite();
                warned = false;
            }
        } catch (IOException error) {
            submitted = null;
            if (!warned) {
                warned = true;
                report.accept(error.getMessage());
            }
            return;
        }
        submit(BookData.capture(book));
    }

    /** Avoid touching the file when the latest successful snapshot still represents the book. */
    private void submit(BookData next) {
        if (next.equals(submitted)) return;
        pending =
                worker.submit(
                        () -> {
                            store.save(next);
                            return null;
                        });
        submitted = next;
    }

    /** Convert worker exceptions into the same recoverable errors used by the file store. */
    private void awaitWrite() throws IOException {
        if (pending == null) return;
        try {
            pending.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Save interrupted", e);
        } catch (ExecutionException e) {
            throw new IOException("Save failed: " + e.getCause(), e.getCause());
        } finally {
            pending = null;
        }
    }

    /**
     * Wait for the final snapshot before allowing the window to close. Failed writes can be
     * retried.
     */
    public void flush() throws IOException {
        try {
            awaitWrite();
            submit(BookData.capture(book));
            awaitWrite();
        } catch (IOException e) {
            submitted = null;
            throw e;
        }
    }

    @Override
    public void close() {
        timer.stop();
        worker.shutdown();
    }
}
