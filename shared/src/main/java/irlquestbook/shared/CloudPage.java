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

    /** A command never supplies the actor, completion recipient or XP amount. */
    public enum Action {
        COMPLETE,
        REOPEN,
        CHECK,
        UNCHECK,
        CLAIM,
        CLAIM_ALL
    }

    public record Command(Long expectedRevision, UUID questId, Action action, UUID targetId) {}

    /** Exactly one payload per operation. Retries must repeat the original ID and content. */
    public record Operation(
            UUID id, Long expectedRevision, CloudPage page, Command progress, UUID inverseOf) {}

    /**
     * The operation ID is visible only to its author. No actor identifiers or hidden assignments.
     */
    public record Change(long revision, UUID operationId, String action, String occurredAt) {}

    /** A complete personalized snapshot also covers gaps caused by membership or legacy writes. */
    public record Changes(Snapshot snapshot, List<Change> changes, boolean reset) {}

    public record Activity(
            long revision,
            String actor,
            String action,
            UUID questId,
            UUID targetId,
            int xp,
            String occurredAt) {}

    /** Public completion labels, personalized eligibility and members-only activity. */
    public record Progress(
            Set<UUID> mine,
            Map<UUID, String> completedBy,
            long xp,
            List<Activity> recent,
            Integer unreadComments) {
        public Progress(
                Set<UUID> mine, Map<UUID, String> completedBy, long xp, List<Activity> recent) {
            this(mine, completedBy, xp, recent, null);
        }
    }

    public record Snapshot(
            long revision,
            Map<UUID, Long> entityRevisions,
            CloudPage page,
            PageAccess.Role role,
            Progress progress,
            boolean collaboration) {
        /** Older servers omit this capability, so older snapshots keep the legacy save path. */
        public Snapshot(
                long revision,
                Map<UUID, Long> entityRevisions,
                CloudPage page,
                PageAccess.Role role,
                Progress progress) {
            this(revision, entityRevisions, page, role, progress, true);
        }

        public Snapshot(
                long revision,
                Map<UUID, Long> entityRevisions,
                CloudPage page,
                PageAccess.Role role) {
            this(revision, entityRevisions, page, role, null, false);
        }
    }

    public record Summary(
            UUID id,
            String name,
            long revision,
            int quests,
            PageAccess.Role role,
            boolean pinned,
            int position,
            int unreadComments) {}

    public record Member(UUID accountId, String name, PageAccess.Role role) {}

    public record Grant(Long expectedRevision, PageAccess.Role role) {}

    public record Transfer(Long expectedRevision, UUID accountId) {}

    public record Sidebar(Boolean pinned, Integer position) {}
}
