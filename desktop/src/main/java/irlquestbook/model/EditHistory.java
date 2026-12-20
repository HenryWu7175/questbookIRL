package irlquestbook.model;

import javafx.beans.property.*;

import java.util.*;
import java.util.function.*;

/** Bounded history for one editing session. Commands keep the original model identities. */
public final class EditHistory {
    private record Edit(Page page, Runnable undo, Runnable redo, boolean rename) {}

    private final Deque<Edit> past = new ArrayDeque<>(), future = new ArrayDeque<>();
    private final ReadOnlyBooleanWrapper canUndo = new ReadOnlyBooleanWrapper();
    private final ReadOnlyBooleanWrapper canRedo = new ReadOnlyBooleanWrapper();
    private final QuestBook book;
    private boolean replaying;
    private int session;

    EditHistory(QuestBook book) {
        this.book = book;
        book.editModeProperty()
                .addListener(
                        (obs, old, editing) -> {
                            session++;
                            past.clear();
                            future.clear();
                            refresh();
                        });
    }

    public ReadOnlyBooleanProperty canUndoProperty() {
        return canUndo.getReadOnlyProperty();
    }

    public ReadOnlyBooleanProperty canRedoProperty() {
        return canRedo.getReadOnlyProperty();
    }

    private void refresh() {
        canUndo.set(!past.isEmpty());
        canRedo.set(!future.isEmpty());
    }

    void record(Page page, Runnable undo, Runnable redo) {
        push(new Edit(page, undo, redo, false));
    }

    /** Consecutive keystrokes in one page name form one rename. */
    public void rename(Page page, String before, String after) {
        if (replaying || !book.getEditMode()) return;
        Edit last = past.peek();
        Runnable undo =
                last != null && last.rename && last.page == page
                        ? past.pop().undo
                        : () -> page.setName(before);
        push(new Edit(page, undo, () -> page.setName(after), true));
    }

    private void push(Edit edit) {
        if (replaying || !book.getEditMode()) return;
        past.push(edit);
        if (past.size() > 50) past.removeLast();
        future.clear();
        refresh();
    }

    /** Finish once on release or panel close. Ignore unchanged gestures and stale sessions. */
    private <T> Runnable begin(Page page, Supplier<T> capture, Consumer<T> restore) {
        if (!book.getEditMode() || replaying) return () -> {};
        int started = session;
        T before = capture.get();
        return () -> {
            if (started != session) return;
            T after = capture.get();
            if (!before.equals(after))
                record(page, () -> restore.accept(before), () -> restore.accept(after));
        };
    }

    public Runnable beginMap(Page page) {
        return begin(page, page::snapshot, page::restoreMap);
    }

    public Runnable beginDetails(Page page, Quest quest) {
        return begin(page, quest::details, quest::restoreDetails);
    }

    public void editMap(Page page, Runnable change) {
        Runnable commit = beginMap(page);
        change.run();
        commit.run();
    }

    /** Return the affected page so the sidebar can reveal edits made on another canvas. */
    public Page replay(boolean redo) {
        Deque<Edit> from = redo ? future : past;
        if (!book.getEditMode() || replaying || from.isEmpty()) return null;
        Edit edit = from.peek();
        replaying = true;
        try {
            (redo ? edit.redo : edit.undo).run();
            (redo ? past : future).push(from.pop());
            refresh();
            return book.getPages().contains(edit.page) ? edit.page : null;
        } finally {
            replaying = false;
        }
    }
}
