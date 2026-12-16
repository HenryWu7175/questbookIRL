package irlquestbook.view;

import irlquestbook.model.Page;
import irlquestbook.model.Quest;

import javafx.geometry.Point2D;

import java.util.*;

/** Snapshot of page connectivity for navigation, selection and layout. */
final class QuestlineLayout {
    private static final double STEP = 90;
    private static final double GAP = 120;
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

    /** Pack separate questlines in rows, keeping the whole page reasonably compact. */
    void format() {
        Set<Quest> visited = new HashSet<>();
        List<Map<Quest, Point2D>> layouts = new ArrayList<>();
        double area = 0;
        for (Quest start : children.keySet()) {
            if (visited.contains(start)) continue;
            Map<Quest, Point2D> positions = arrange(component(start, visited));
            layouts.add(positions);
            area += (maxX(positions) + GAP) * (maxY(positions) + GAP);
        }
        double rowWidth = Math.sqrt(area * 1.5);
        double x = 0, y = 0, rowHeight = 0;
        for (Map<Quest, Point2D> positions : layouts) {
            double width = maxX(positions) + GAP;
            if (x > 0 && x + width > rowWidth) {
                y += rowHeight;
                x = 0;
                rowHeight = 0;
            }
            for (var entry : positions.entrySet()) {
                Quest quest = entry.getKey();
                quest.xProperty().set(75 + x + entry.getValue().getX());
                quest.yProperty().set(90 + y + entry.getValue().getY());
            }
            rowHeight = Math.max(rowHeight, maxY(positions) + GAP);
            x += width;
        }
    }

    private static double maxX(Map<Quest, Point2D> positions) {
        return positions.values().stream().mapToDouble(Point2D::getX).max().orElseThrow();
    }

    private static double maxY(Map<Quest, Point2D> positions) {
        return positions.values().stream().mapToDouble(Point2D::getY).max().orElseThrow();
    }

    /** Assign each quest to the column after its last parent. A merge is placed only once. */
    private Map<Quest, Point2D> arrange(List<Quest> line) {
        Map<Quest, Integer> remaining = new HashMap<>();
        List<Quest> column = new ArrayList<>();
        for (Quest quest : line) {
            remaining.put(quest, quest.getPrereqs().size());
            if (quest.getPrereqs().isEmpty()) column.add(quest);
        }
        Map<Quest, Point2D> positions = new LinkedHashMap<>();
        double x = 0;
        while (!column.isEmpty()) {
            Map<Quest, Double> targets = new HashMap<>();
            for (Quest quest : column) targets.put(quest, targetY(quest, positions));
            column.sort(Comparator.comparingDouble(targets::get));
            double previous = Double.NEGATIVE_INFINITY;
            List<Quest> next = new ArrayList<>();
            for (Quest quest : column) {
                // Enforce minimum separation even when different families converge on one slot.
                double y = Math.max(targets.get(quest), previous + STEP);
                positions.put(quest, new Point2D(x, y));
                previous = y;
                for (Quest child : children.get(quest)) {
                    if (remaining.merge(child, -1, Integer::sum) == 0) next.add(child);
                }
            }
            x += STEP;
            column = next;
        }
        double top = positions.values().stream().mapToDouble(Point2D::getY).min().orElseThrow();
        positions.replaceAll((quest, point) -> point.subtract(0, top));
        return positions;
    }

    /**
     * Equal horizontal and vertical steps give 45 degrees. Fan siblings above and below the parent,
     * reserving the center slot for odd counts. Merges aim between their parents.
     */
    private double targetY(Quest quest, Map<Quest, Point2D> positions) {
        List<Quest> parents = quest.getPrereqs();
        if (parents.isEmpty()) return 0;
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
