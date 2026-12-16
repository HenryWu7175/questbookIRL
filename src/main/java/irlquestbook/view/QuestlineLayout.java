package irlquestbook.view;

import irlquestbook.model.Page;
import irlquestbook.model.Quest;

import javafx.geometry.Point2D;

import java.util.*;

/** Snapshot of page connectivity for navigation, selection and layout. */
final class QuestlineLayout {
    private static final double STEP = 90;

    private final Map<Quest, List<Quest>> children = new LinkedHashMap<>();
    private final Map<Quest, Integer> siblingIndex = new HashMap<>();

    QuestlineLayout(Page page) {
        for (Quest quest : page.getQuests()) children.put(quest, new ArrayList<>());
        children.forEach(
                (quest, ignored) -> {
                    for (Quest parent : quest.getPrereqs()) {
                        List<Quest> siblings = children.get(parent);
                        if (quest.getPrereqs().size() == 1)
                            siblingIndex.put(quest, siblings.size());
                        siblings.add(quest);
                    }
                });
    }

    List<Quest> connectedTo(Quest start) {
        return component(start, new HashSet<>());
    }

    /** Traverse both ways so siblings and multiple prerequisites stay in the same questline. */
    private List<Quest> component(Quest start, Set<Quest> visited) {
        List<Quest> result = new ArrayList<>();
        Deque<Quest> queue = new ArrayDeque<>();
        queue.add(start);
        while (!queue.isEmpty()) {
            Quest quest = queue.remove();
            if (!visited.add(quest)) continue;
            result.add(quest);
            queue.addAll(quest.getPrereqs());
            queue.addAll(children.get(quest));
        }
        return result;
    }

    /** Focus the entire component containing the marker nearest the viewport center. */
    List<Quest> nearest(Point2D center) {
        return children.keySet().stream()
                .min(
                        Comparator.comparingDouble(
                                q ->
                                        center.distance(
                                                q.getX() + QuestView.SIZE / 2,
                                                q.getY() + QuestView.SIZE / 2)))
                .map(this::connectedTo)
                .orElseGet(List::of);
    }

    /**
     * Reserve every root before placing children so another questline cannot displace it. Process a
     * shared descendant only once, after every parent has been positioned.
     */
    void format() {
        Map<Quest, Integer> remaining = new HashMap<>();
        Map<Quest, Point2D> positions = new LinkedHashMap<>();
        NavigableMap<Double, NavigableSet<Double>> occupied = new TreeMap<>();
        Deque<Quest> ready = new ArrayDeque<>();
        for (Quest quest : children.keySet()) {
            int count = quest.getPrereqs().size();
            remaining.put(quest, count);
            if (count == 0) {
                positions.put(quest, reserve(occupied, quest.getX(), quest.getY()));
                ready.add(quest);
            }
        }
        while (!ready.isEmpty()) {
            Quest parent = ready.remove();
            for (Quest child : children.get(parent)) {
                if (remaining.merge(child, -1, Integer::sum) != 0) continue;
                double rightmost =
                        child.getPrereqs().stream()
                                .mapToDouble(q -> positions.get(q).getX())
                                .max()
                                .orElseThrow();
                positions.put(
                        child, reserve(occupied, rightmost + STEP, targetY(child, positions)));
                ready.add(child);
            }
        }
        positions.forEach(
                (quest, point) -> {
                    quest.xProperty().set(point.getX());
                    quest.yProperty().set(point.getY());
                });
    }

    /**
     * Only inspect columns close enough for two square markers to overlap. Move a conflicting
     * marker down in grid steps, preserving its horizontal distance from its parents.
     */
    private Point2D reserve(
            NavigableMap<Double, NavigableSet<Double>> occupied, double x, double y) {
        var nearby = occupied.subMap(x - QuestView.SIZE, false, x + QuestView.SIZE, false);
        for (double candidate = y; ; candidate += STEP) {
            boolean free = true;
            for (var column : nearby.values()) {
                Double neighbor = column.higher(candidate - QuestView.SIZE);
                if (neighbor != null && neighbor < candidate + QuestView.SIZE) {
                    free = false;
                    break;
                }
            }
            if (free) {
                occupied.computeIfAbsent(x, ignored -> new TreeSet<>()).add(candidate);
                return new Point2D(x, candidate);
            }
        }
    }

    /**
     * Equal horizontal and vertical steps give 45 degrees. Fan siblings above and below the parent,
     * reserving the center slot for odd counts. Merges aim between their parents.
     */
    private double targetY(Quest quest, Map<Quest, Point2D> positions) {
        List<Quest> parents = quest.getPrereqs();

        if (parents.size() > 1) {
            return parents.stream()
                    .mapToDouble(p -> positions.get(p).getY())
                    .average()
                    .orElseThrow();
        }
        Quest parent = parents.getFirst();
        List<Quest> siblings = children.get(parent);
        int slot = siblingIndex.get(quest) - siblings.size() / 2;
        if (siblings.size() == 1 || (siblings.size() % 2 == 0 && slot >= 0)) slot++;
        return positions.get(parent).getY() + slot * STEP;
    }
}
