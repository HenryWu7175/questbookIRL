package irlquestbook.shared;

import irlquestbook.shared.CloudPage.Node;

import java.util.*;

/** Only changed quests travel in an inverse. Unedited fields always come from the current page. */
public record PageDelta(String fromName, String toName, List<Node> before, List<Node> after) {
    public static final class Conflict extends RuntimeException {}

    private static Map<UUID, Node> index(List<Node> nodes) {
        Map<UUID, Node> map = new LinkedHashMap<>();
        for (Node node : nodes) map.put(node.id(), node);
        return map;
    }

    public static PageDelta between(CloudPage base, CloudPage draft) {
        if (!base.id().equals(draft.id())) throw new Conflict();
        var old = index(base.quests());
        var next = index(draft.quests());
        var unchanged =
                old.keySet().stream().filter(id -> old.get(id).equals(next.get(id))).toList();
        unchanged.forEach(old::remove);
        unchanged.forEach(next::remove);
        return new PageDelta(
                base.name(), draft.name(), List.copyOf(old.values()), List.copyOf(next.values()));
    }

    /** Treat coordinates as one position and each ordered list as a single editable field. */
    private static <T> T merge(T from, T to, T now) {
        if (Objects.equals(from, to) || Objects.equals(now, to)) return now;
        if (!Objects.equals(now, from)) throw new Conflict();
        return to;
    }

    private static Node mergeNode(Node from, Node to, Node now) {
        if (from == null || to == null || now == null) return merge(from, to, now);
        var pos =
                merge(
                        List.of(from.x(), from.y()),
                        List.of(to.x(), to.y()),
                        List.of(now.x(), now.y()));
        return new Node(
                now.id(),
                merge(from.name(), to.name(), now.name()),
                merge(from.description(), to.description(), now.description()),
                pos.getFirst(),
                pos.getLast(),
                merge(from.manual(), to.manual(), now.manual()),
                merge(from.prerequisites(), to.prerequisites(), now.prerequisites()),
                merge(from.tasks(), to.tasks(), now.tasks()),
                merge(from.rewards(), to.rewards(), now.rewards()),
                merge(from.assignedTo(), to.assignedTo(), now.assignedTo()));
    }

    /** Reject dangling edges and cycles introduced by combining two individually valid drafts. */
    public CloudPage apply(CloudPage current) {
        var old = index(before);
        var next = index(after);
        var nodes = index(current.quests());
        Set<UUID> ids = new LinkedHashSet<>(old.keySet());
        ids.addAll(next.keySet());
        for (var id : ids) {
            Node merged = mergeNode(old.get(id), next.get(id), nodes.get(id));
            if (merged == null) nodes.remove(id);
            else nodes.put(id, merged);
        }
        if (nodes.size() > Limits.MAX_QUESTS) throw new Conflict();
        Map<UUID, List<UUID>> children = new HashMap<>();
        Map<UUID, Integer> remaining = new HashMap<>();
        var ready = new ArrayDeque<UUID>();
        for (var node : nodes.values()) {
            remaining.put(node.id(), node.prerequisites().size());
            if (node.prerequisites().isEmpty()) ready.add(node.id());
            for (var parent : node.prerequisites())
                children.computeIfAbsent(parent, k -> new ArrayList<>()).add(node.id());
        }
        int visited = 0;
        while (!ready.isEmpty()) {
            visited++;
            for (var child : children.getOrDefault(ready.remove(), List.of()))
                if (remaining.merge(child, -1, Integer::sum) == 0) ready.add(child);
        }
        if (visited != nodes.size()) throw new Conflict();
        return new CloudPage(
                current.id(), merge(fromName, toName, current.name()), List.copyOf(nodes.values()));
    }
}
