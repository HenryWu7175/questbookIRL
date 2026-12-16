package irlquestbook.model;

import javafx.beans.property.*;
import javafx.collections.*;

import java.util.*;

/** Owns one directed acyclic quest graph. Edges cannot cross page boundaries. */
public final class Page {
    public static final int MAX_QUESTS = 1000;
    public static final int MAX_NAME = 150;
    public static final int MAX_DESCRIPTION = 10000;

    /** Keep legacy saves readable even if they already exceed the new editor limit. */
    public boolean canAdd(int count) {
        return count >= 0 && count <= MAX_QUESTS - quests.size();
    }

    private final ObservableList<Quest> quests = FXCollections.observableArrayList();
    private final ObservableList<Quest> view = FXCollections.unmodifiableObservableList(quests);
    private final StringProperty name = new SimpleStringProperty("New Page");

    public StringProperty nameProperty() {
        return name;
    }

    public String getName() {
        return name.get();
    }

    public void setName(String value) {
        name.set(Objects.requireNonNull(value));
    }

    public ObservableList<Quest> getQuests() {
        return view;
    }

    /** A merge has multiple possible paths back, so leave that choice to the map. */
    public Optional<Quest> previousQuest(Quest current) {
        return current.getPrereqs().size() == 1
                ? Optional.of(current.getPrereqs().getFirst())
                : Optional.empty();
    }

    /** Incoming prerequisites do not count as onward paths. A fork requires a map choice. */
    public Optional<Quest> nextQuest(Quest current) {
        Quest next = null;
        for (Quest candidate : quests) {
            if (!candidate.getPrereqs().contains(current)) continue;
            if (next != null) return Optional.empty();
            next = candidate;
        }
        return Optional.ofNullable(next);
    }

    public Quest createQuest(double x, double y) {
        if (!canAdd(1)) throw new IllegalStateException("Page is full");
        return restoreQuest(UUID.randomUUID(), "New Quest", "", x, y, false);
    }

    /** Constructs the node here so callers cannot insert the same object into two pages. */
    public Quest restoreQuest(
            UUID id, String title, String text, double x, double y, boolean manual) {
        Quest q = new Quest(id, title, text, x, y, manual);
        quests.add(q);
        return q;
    }

    /** Remove both directions of incident edges before notifying views about the deleted node. */
    public void removeQuest(Quest q) {
        if (!quests.contains(q)) return;
        for (Quest other : quests) other.removePrerequisite(q);
        q.clearPrerequisites();
        quests.remove(q);
    }

    /** Returns false without mutating the graph when an edge is invalid or redundant. */
    public boolean connect(Quest source, Quest dest) {
        return dest != null
                && dest.getPrereqs().size() < Quest.MAX_PREREQUISITES
                && restoreConnection(source, dest);
    }

    /** Retain existing edges in older saves while still enforcing graph integrity. */
    public boolean restoreConnection(Quest source, Quest dest) {
        if (source == dest
                || !quests.contains(source)
                || !quests.contains(dest)
                || dest.getPrereqs().contains(source)
                || wouldCreateCycle(source, dest)) return false;
        dest.addPrerequisite(source);
        return true;
    }

    /** Walk upstream iteratively so shared ancestors are visited only once. */
    private boolean wouldCreateCycle(Quest source, Quest dest) {
        Set<Quest> visited = new HashSet<>();
        Deque<Quest> stack = new ArrayDeque<>();
        stack.push(source);
        while (!stack.isEmpty()) {
            Quest q = stack.pop();
            if (q == dest) return true;
            if (visited.add(q)) stack.addAll(q.getPrereqs());
        }
        return false;
    }

    /** Remove a single directed edge. An absent edge is a harmless no-op. */
    public boolean disconnect(Quest source, Quest dest) {
        return quests.contains(dest) && dest.removePrerequisite(source);
    }
}
