package irlquestbook.backend;

import static irlquestbook.backend.ApiErrors.invalid;

import irlquestbook.shared.CloudPage;
import irlquestbook.shared.CloudPage.*;
import irlquestbook.shared.Limits;

import java.util.*;

/** Validate a complete, acyclic graph before any part of it is persisted. */
final class CloudGraph {
    private CloudGraph() {}

    private static void require(boolean valid) {
        if (!valid)
            throw invalid("Check the page identifiers, graph, assignments and size limits.");
    }

    private static <T> void check(List<T> values, int max) {
        require(
                values != null
                        && values.size() <= max
                        && values.stream().noneMatch(Objects::isNull));
    }

    private static void add(Map<UUID, Object> entities, UUID id, Object entity) {
        require(id != null && entities.putIfAbsent(id, entity) == null);
    }

    static Map<UUID, Object> index(CloudPage page, Set<UUID> editors) {
        require(page != null);
        PageValidation.name(page.name());
        check(page.quests(), Limits.MAX_QUESTS);
        Map<UUID, Object> entities = new HashMap<>();
        add(entities, page.id(), page);
        Map<UUID, Integer> degree = new HashMap<>();
        Map<UUID, List<UUID>> children = new HashMap<>();
        for (Node q : page.quests()) {
            add(entities, q.id(), q);
            PageValidation.name(q.name());
            PageValidation.text(q.description(), Limits.MAX_DESCRIPTION);
            PageValidation.coordinate(q.x());
            PageValidation.coordinate(q.y());
            require(
                    q.manual() != null
                            && (q.assignedTo() == null || editors.contains(q.assignedTo())));
            check(q.prerequisites(), Limits.MAX_PREREQUISITES);
            check(q.tasks(), Limits.MAX_SUBTASKS);
            check(q.rewards(), Limits.MAX_REWARDS);
            require(new HashSet<>(q.prerequisites()).size() == q.prerequisites().size());
            degree.put(q.id(), q.prerequisites().size());
            for (UUID parent : q.prerequisites())
                children.computeIfAbsent(parent, k -> new ArrayList<>()).add(q.id());
            for (Task task : q.tasks()) {
                add(entities, task.id(), task);
                PageValidation.name(task.name());
                require(task.completed() != null);
            }
            for (Reward reward : q.rewards()) {
                add(entities, reward.id(), reward);
                PageValidation.name(reward.name());
                require(
                        reward.claimed() != null
                                && reward.xp() != null
                                && reward.xp() >= 0
                                && reward.xp() <= Limits.MAX_REWARD_XP);
            }
        }
        // Missing parents and cycles both leave unresolved nodes after topological traversal.
        Deque<UUID> ready = new ArrayDeque<>();
        degree.forEach(
                (id, count) -> {
                    if (count == 0) ready.add(id);
                });
        int visited = 0;
        while (!ready.isEmpty()) {
            visited++;
            for (UUID child : children.getOrDefault(ready.remove(), List.of()))
                if (degree.merge(child, -1, Integer::sum) == 0) ready.add(child);
        }
        require(visited == degree.size());
        return entities;
    }

    /** Record the page revision at which each entity last changed. */
    static Map<UUID, Long> versions(
            Set<UUID> editors, Snapshot old, Map<UUID, Object> next, long revision) {
        Map<UUID, Object> before = old == null ? Map.of() : index(old.page(), editors);
        Map<UUID, Long> result = new HashMap<>();
        next.forEach(
                (id, value) ->
                        result.put(
                                id,
                                value.equals(before.get(id))
                                        ? old.entityRevisions().get(id)
                                        : revision));
        return result;
    }
}
