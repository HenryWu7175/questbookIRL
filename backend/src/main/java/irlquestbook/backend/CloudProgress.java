package irlquestbook.backend;

import static irlquestbook.backend.ApiErrors.*;
import static irlquestbook.backend.PagePermissions.forbidden;

import irlquestbook.shared.CloudPage;
import irlquestbook.shared.CloudPage.*;
import irlquestbook.shared.CooperativeRewards;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;

/** All progress mutations run under the same page lock and transaction as the graph revision. */
@Service
final class CloudProgress {
    private final JdbcTemplate db;

    CloudProgress(JdbcTemplate db) {
        this.db = db;
    }

    /** Return only the caller's eligibility. Link readers never receive the member roster. */
    Progress view(UUID owner, UUID page, UUID actor, boolean member) {
        Set<UUID> mine = new HashSet<>();
        Map<UUID, String> names = new HashMap<>();
        db.query(
                """
SELECT quest_id,actor_id,CASE WHEN actor_id IS NULL THEN 'Anonymous' ELSE coalesce(display_name,'Member') END FROM quest_completions
LEFT JOIN accounts ON id=actor_id WHERE owner_id=? AND page_id=?
""",
                r -> {
                    UUID id = r.getObject(1, UUID.class);
                    if (actor.equals(r.getObject(2, UUID.class))) mine.add(id);
                    names.put(id, r.getString(3));
                },
                owner,
                page);
        long xp = db.queryForObject("SELECT cloud_xp FROM accounts WHERE id=?", Long.class, actor);
        List<Activity> recent =
                member
                        ? db.query(
                                """
SELECT revision,coalesce(display_name,'Member'),action,quest_id,target_id,xp,occurred_at
FROM page_activity LEFT JOIN accounts ON id=actor_id WHERE owner_id=? AND page_id=?
ORDER BY revision DESC,occurred_at DESC LIMIT 20
""",
                                (r, n) ->
                                        new Activity(
                                                r.getLong(1),
                                                r.getString(2),
                                                r.getString(3),
                                                r.getObject(4, UUID.class),
                                                r.getObject(5, UUID.class),
                                                r.getInt(6),
                                                r.getTimestamp(7).toInstant().toString()),
                                owner,
                                page)
                        : List.of();
        return new Progress(
                mine,
                names,
                xp,
                recent,
                db.queryForObject(
                        "SELECT unread_comments(?,?,?)", Integer.class, owner, page, actor));
    }

    private record Change(UUID owner, UUID page, UUID actor, long revision) {}

    private void event(Change change, String action, UUID quest, UUID target, int xp) {
        db.update(
                """
INSERT INTO page_activity(event_id,owner_id,page_id,revision,actor_id,action,quest_id,target_id,xp)
VALUES(?,?,?,?,?,?,?,?,?)
""",
                UUID.randomUUID(),
                change.owner(),
                change.page(),
                change.revision(),
                change.actor(),
                action,
                quest,
                target,
                xp);
    }

    private static boolean finished(Node node) {
        return node.tasks().isEmpty()
                ? node.manual()
                : node.tasks().stream().allMatch(Task::completed);
    }

    private static boolean claimed(Node node) {
        return node.rewards().stream().anyMatch(Reward::claimed);
    }

    private static void require(boolean valid) {
        if (!valid)
            throw invalid(
                    "Use progress actions for tasks and rewards. Reopen completed quests before"
                            + " changing their tasks or rewards.");
    }

    /**
     * Full-page writes can rearrange content but cannot manufacture completion or erase a claim.
     */
    void structure(UUID owner, UUID actor, Snapshot prior, CloudPage next, long revision) {
        var change = new Change(owner, next.id(), actor, revision);
        Map<UUID, Node> old = new HashMap<>();
        if (prior != null) for (var node : prior.page().quests()) old.put(node.id(), node);
        for (var node : next.quests()) {
            var before = old.remove(node.id());
            if (prior == null) {
                // Imports retain their progress without inventing historical recipients or XP.
                continue;
            } else if (before == null) {
                require(
                        !node.manual()
                                && node.tasks().stream().noneMatch(Task::completed)
                                && !claimed(node));
            } else {
                require(
                        before.manual().equals(node.manual())
                                && finished(before) == finished(node));
                if (finished(before) || claimed(before)) {
                    require(
                            before.tasks().equals(node.tasks())
                                    && before.rewards().equals(node.rewards()));
                } else {
                    Set<UUID> checked = new HashSet<>();
                    for (Task task : before.tasks()) if (task.completed()) checked.add(task.id());
                    for (Task task : node.tasks())
                        if (task.completed()) require(checked.remove(task.id()));
                    require(checked.isEmpty() && !claimed(node));
                }
            }
            if (!Objects.equals(before == null ? null : before.assignedTo(), node.assignedTo()))
                event(
                        change,
                        node.assignedTo() == null ? "UNASSIGN" : "ASSIGN",
                        node.id(),
                        node.assignedTo(),
                        0);
        }
        for (var removed : old.values()) {
            require(!claimed(removed));
            db.update(
                    "DELETE FROM quest_completions WHERE owner_id=? AND page_id=? AND quest_id=?",
                    owner,
                    next.id(),
                    removed.id());
        }
    }

    private void recordCompletion(Change change, UUID quest) {
        db.update(
                "INSERT INTO quest_completions(owner_id,page_id,quest_id,actor_id) VALUES(?,?,?,?)",
                change.owner(),
                change.page(),
                quest,
                change.actor());
    }

    /** Walk all ancestors so a locked intermediate quest cannot unlock a descendant. */
    private static void checkPrerequisites(Node node, Map<UUID, Node> nodes) {
        var pending = new ArrayDeque<>(node.prerequisites());
        var seen = new HashSet<UUID>();
        while (!pending.isEmpty()) {
            UUID id = pending.remove();
            if (!seen.add(id)) continue;
            Node parent = nodes.get(id);
            if (!finished(parent)) throw forbidden();
            pending.addAll(parent.prerequisites());
        }
    }

    /** Select the recipient only on the transition from unfinished to finished. */
    CloudPage apply(UUID owner, UUID actor, Snapshot prior, Command command) {
        PageValidation.revision(command.expectedRevision(), prior.revision());
        if (command.questId() == null || command.action() == null)
            throw invalid("Choose a quest and progress action.");
        CloudPage page = prior.page();
        Map<UUID, Node> nodes = new LinkedHashMap<>();
        for (Node node : page.quests()) nodes.put(node.id(), node);
        Node q = nodes.get(command.questId());
        if (q == null) throw missing();
        checkPrerequisites(q, nodes);
        UUID target = command.targetId();
        boolean manual = q.manual();
        var tasks = new ArrayList<>(q.tasks());
        var rewards = new ArrayList<>(q.rewards());
        Change change = new Change(owner, page.id(), actor, prior.revision() + 1);
        switch (command.action()) {
            case COMPLETE, REOPEN -> {
                require(tasks.isEmpty() && target == null);
                manual = command.action() == Action.COMPLETE;
                if (manual == q.manual()) throw stale();
                if (!manual && !CooperativeRewards.canReopen(claimed(q))) throw forbidden();
            }
            case CHECK, UNCHECK -> {
                boolean checked = command.action() == Action.CHECK;
                if (!checked && !CooperativeRewards.canReopen(claimed(q))) throw forbidden();
                Task task =
                        tasks.stream()
                                .filter(t -> t.id().equals(target))
                                .findFirst()
                                .orElseThrow(ApiErrors::missing);
                if (task.completed() == checked) throw stale();
                tasks.set(tasks.indexOf(task), new Task(task.id(), task.name(), checked));
                event(change, command.action().name(), q.id(), target, 0);
            }
            case CLAIM, CLAIM_ALL -> {
                require((command.action() == Action.CLAIM) == (target != null));
                if (!finished(q)) throw forbidden();
                var recipients =
                        db.queryForList(
                                "SELECT actor_id FROM quest_completions WHERE owner_id=? AND"
                                        + " page_id=? AND quest_id=?",
                                UUID.class,
                                owner,
                                page.id(),
                                q.id());
                if (recipients.isEmpty()
                        || !CooperativeRewards.canClaim(actor, recipients.getFirst(), false))
                    throw forbidden();
                int credit = 0;
                boolean changed = false;
                for (int i = 0; i < rewards.size(); i++) {
                    var reward = rewards.get(i);
                    if (!CooperativeRewards.canClaim(actor, recipients.getFirst(), reward.claimed())
                            || (target != null && !target.equals(reward.id()))) continue;
                    rewards.set(i, new Reward(reward.id(), reward.name(), true, reward.xp()));
                    event(change, "CLAIM", q.id(), reward.id(), reward.xp());
                    credit = Math.addExact(credit, reward.xp());
                    changed = true;
                }
                if (!changed) throw stale();
                if (db.update("UPDATE accounts SET cloud_xp=cloud_xp+? WHERE id=?", credit, actor)
                        != 1) throw missing();
            }
        }
        Node updated =
                new Node(
                        q.id(),
                        q.name(),
                        q.description(),
                        q.x(),
                        q.y(),
                        manual,
                        q.prerequisites(),
                        tasks,
                        rewards,
                        q.assignedTo());
        if (finished(q) != finished(updated)) {
            if (finished(updated)) {
                recordCompletion(change, q.id());
                event(change, "COMPLETE", q.id(), null, 0);
            } else {
                db.update(
                        "DELETE FROM quest_completions WHERE owner_id=? AND page_id=? AND"
                                + " quest_id=?",
                        owner,
                        page.id(),
                        q.id());
                event(change, "REOPEN", q.id(), null, 0);
            }
        }
        nodes.put(q.id(), updated);
        return new CloudPage(page.id(), page.name(), List.copyOf(nodes.values()));
    }
}
