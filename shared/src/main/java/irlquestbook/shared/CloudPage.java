package irlquestbook.shared;

import java.util.*;

/** One portable quest graph. Never include a guest profile, device session or accumulated XP. */
public record CloudPage(UUID id, String name, List<Node> quests) {
    public record Node(
            UUID id,
            String name,
            String description,
            Double x,
            Double y,
            Boolean manual,
            List<UUID> prerequisites,
            List<Task> tasks,
            List<Reward> rewards,
            UUID assignedTo) {}

    public record Task(UUID id, String name, Boolean completed) {}

    public record Reward(UUID id, String name, Boolean claimed, Integer xp) {}

    /** Zero creates a page. Later writes must cite a revision the caller actually read. */
    public record Write(Long expectedRevision, CloudPage page) {}

    public record Snapshot(
            long revision, Map<UUID, Long> entityRevisions, CloudPage page, PageAccess.Role role) {}

    public record Summary(
            UUID id,
            String name,
            long revision,
            int quests,
            PageAccess.Role role,
            boolean pinned,
            int position) {}

    public record Member(UUID accountId, String name, PageAccess.Role role) {}

    public record Grant(Long expectedRevision, PageAccess.Role role) {}

    public record Transfer(Long expectedRevision, UUID accountId) {}

    public record Sidebar(Boolean pinned, Integer position) {}
}
