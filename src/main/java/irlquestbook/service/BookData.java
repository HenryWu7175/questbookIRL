package irlquestbook.service;

import irlquestbook.model.*;

import java.util.*;

/**
 * Versioned snapshot. Only plain immutable data crosses the JavaFX thread boundary. Boxed fields
 * make missing JSON values distinguishable from zero and false.
 */
public record BookData(
        Integer version, String username, Long xp, List<PageData> pages, String avatar) {
    BookData(Integer version, String username, Long xp, List<PageData> pages) {
        this(version, username, xp, pages, null);
    }

    static final int VERSION = 3;

    /** Page and quest order is the display order. */
    record PageData(UUID id, String name, List<NodeData> quests) {}

    /** References are IDs to preserve sharing without recursive serialization. */
    record NodeData(
            UUID id,
            String name,
            String description,
            Double x,
            Double y,
            Boolean manual,
            List<UUID> prerequisites,
            List<TaskData> tasks,
            List<RewardData> rewards) {}

    record TaskData(UUID id, String name, Boolean completed) {}

    /** Zero denotes an ordinary reward. Experience awards must be positive. */
    record RewardData(UUID id, String name, Boolean claimed, Integer xp) {}

    /** Copy live values on the application thread before handing them to the writer. */
    public static BookData capture(QuestBook book) {
        UserProfile user = book.getProfile();
        return new BookData(
                VERSION,
                user.getUsername(),
                user.getTotalXP(),
                book.getPages().stream()
                        .map(
                                p ->
                                        new PageData(
                                                p.getId(),
                                                p.getName(),
                                                p.getQuests().stream()
                                                        .map(BookData::captureQuest)
                                                        .toList()))
                        .toList(),
                user.avatarProperty().get().name());
    }

    static NodeData captureQuest(Quest q) {
        return new NodeData(
                q.getId(),
                q.getName(),
                q.getDescription(),
                q.getX(),
                q.getY(),
                q.isManual(),
                q.getPrereqs().stream().map(Quest::getId).toList(),
                q.getSubtasks().stream()
                        .map(t -> new TaskData(t.getId(), t.getName(), t.getCompleted()))
                        .toList(),
                q.getRewards().stream()
                        .map(
                                r ->
                                        new RewardData(
                                                r.getId(),
                                                r.getName(),
                                                r.getClaimed(),
                                                r instanceof XP award ? award.getXpAmount() : 0))
                        .toList());
    }

    /** Build an unpublished graph first. A bad reference invalidates the entire load. */
    QuestBook restore() {
        if (version < 1 || version > VERSION)
            throw new IllegalArgumentException("Unsupported save version");
        QuestBook book =
                new QuestBook(
                        new UserProfile(
                                username,
                                xp,
                                avatar == null
                                        ? UserProfile.Avatar.USER
                                        : UserProfile.Avatar.valueOf(avatar)));
        Set<UUID> ids = new HashSet<>();
        for (PageData data : pages) {
            Page page = new Page(identity(data.id, ids, version < VERSION));
            book.addPage(page);
            page.setName(data.name);
            restoreNodes(page, data.quests, ids, version < VERSION);
        }
        // Version 2 records that onboarding has run, even if the user later removes the examples.
        if (version == 1) book.addStarterQuestline();
        return book;
    }

    /** Only legacy saves and detached copies may generate new child identifiers. */
    private static UUID identity(UUID id, Set<UUID> ids, boolean fresh) {
        UUID value = fresh ? UUID.randomUUID() : Objects.requireNonNull(id);
        if (!ids.add(value)) throw new IllegalArgumentException("Duplicate identifier");
        return value;
    }

    /** Allocate all endpoints before linking forward references and shared parents. */
    static void restoreNodes(
            Page page, List<NodeData> quests, Set<UUID> ids, boolean freshChildren) {
        Map<UUID, Quest> local = new HashMap<>();
        for (NodeData node : quests) {
            if (!ids.add(node.id)) throw new IllegalArgumentException("Duplicate quest ID");
            Quest q =
                    page.restoreQuest(
                            node.id, node.name, node.description, node.x, node.y, node.manual);
            local.put(node.id, q);
            for (TaskData t : node.tasks) {
                Subtask task =
                        new Subtask(
                                identity(t.id, ids, freshChildren), Objects.requireNonNull(t.name));
                task.setCompleted(t.completed);
                q.restoreSubtask(task);
            }
            for (RewardData r : node.rewards) {
                UUID rewardId = identity(r.id, ids, freshChildren);
                q.restoreReward(
                        r.xp == 0
                                ? new Reward(rewardId, r.name, r.claimed)
                                : XP.restore(rewardId, r.name, r.xp, r.claimed));
            }
        }
        for (NodeData node : quests)
            for (UUID source : node.prerequisites) {
                if (!page.restoreConnection(local.get(source), local.get(node.id)))
                    throw new IllegalArgumentException("Invalid prerequisite for " + node.id);
            }
    }
}
