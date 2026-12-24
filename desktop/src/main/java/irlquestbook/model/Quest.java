package irlquestbook.model;

import irlquestbook.shared.Limits;

import javafx.beans.Observable;
import javafx.beans.binding.*;
import javafx.beans.property.*;
import javafx.collections.*;

import java.util.*;

/**
 * A task on a page. Progress is derived from live dependencies and is never serialized as a state
 * enum.
 */
public final class Quest {
    private final UUID id;
    private final StringProperty name = new SimpleStringProperty(),
            description = new SimpleStringProperty();
    private final DoubleProperty x = new SimpleDoubleProperty(), y = new SimpleDoubleProperty();
    private final BooleanProperty manual = new SimpleBooleanProperty();
    private final BooleanProperty rewardRecipient = new SimpleBooleanProperty(true);
    private final ObservableList<Quest> prerequisites =
            FXCollections.observableArrayList(q -> new Observable[] {q.stateProperty()});
    private final ObservableList<Subtask> tasks =
            FXCollections.observableArrayList(t -> new Observable[] {t.completedProperty()});
    private final ObservableList<Reward> rewards =
            FXCollections.observableArrayList(r -> new Observable[] {r.claimedProperty()});
    private final ObservableList<Quest> prerequisiteView =
            FXCollections.unmodifiableObservableList(prerequisites);
    private final ObservableList<Subtask> taskView =
            FXCollections.unmodifiableObservableList(tasks);
    private final ObservableList<Reward> rewardView =
            FXCollections.unmodifiableObservableList(rewards);
    private final ObjectBinding<QuestState> state =
            Bindings.createObjectBinding(
                    this::calculateState, prerequisites, tasks, rewards, manual, rewardRecipient);
    // A partial claim does not change COMPLETED, so observe the rewards themselves.
    private final BooleanBinding hasClaimedReward =
            Bindings.createBooleanBinding(
                    () -> rewards.stream().anyMatch(Reward::getClaimed), rewards);

    /** Restores identity and independent progress before the page reconnects edges. */
    Quest(UUID id, String title, String text, double x, double y, boolean manual) {
        this.id = Objects.requireNonNull(id);
        name.set(Objects.requireNonNull(title));
        description.set(Objects.requireNonNull(text));
        if (!Double.isFinite(x) || !Double.isFinite(y))
            throw new IllegalArgumentException("Invalid quest coordinates");
        this.x.set(x);
        this.y.set(y);
        this.manual.set(manual);
    }

    /** Completion goes straight to green unless a reward still needs to be claimed. */
    private QuestState calculateState() {
        for (Quest q : prerequisites) if (!q.isCompleted()) return QuestState.LOCKED;
        if (tasks.isEmpty() ? !manual.get() : tasks.stream().anyMatch(t -> !t.getCompleted()))
            return QuestState.AVAILABLE;
        if (rewardRecipient.get() && rewards.stream().anyMatch(r -> !r.getClaimed()))
            return QuestState.COMPLETED;
        return QuestState.CLAIMED;
    }

    /**
     * A shared completion unlocks children for everyone. Only its recipient sees pending rewards.
     */
    public void setRewardRecipient(boolean recipient) {
        rewardRecipient.set(recipient);
    }

    public boolean isCompleted() {
        return state.get() == QuestState.COMPLETED || state.get() == QuestState.CLAIMED;
    }

    /** Completing a standalone quest is allowed only when its prerequisites are satisfied. */
    public void complete() {
        if (tasks.isEmpty() && state.get() == QuestState.AVAILABLE) manual.set(true);
    }

    public BooleanBinding hasClaimedRewardProperty() {
        return hasClaimedReward;
    }

    /** Reopen only a manually completed quest, before the first reward is paid. */
    public void undoCompletion() {
        if (tasks.isEmpty() && isCompleted() && !hasClaimedReward.get()) manual.set(false);
    }

    /** A claimed reward freezes completed tasks. Tasks added later can still be finished. */
    public void toggleSubtask(Subtask task) {
        if (!tasks.contains(task) || state.get() == QuestState.LOCKED) return;
        if (task.getCompleted() && hasClaimedReward.get()) return;
        task.setCompleted(!task.getCompleted());
    }

    public boolean isManual() {
        return manual.get();
    }

    record TaskEdit(Subtask task, String name) {}

    record RewardEdit(Reward reward, String name) {}

    record Details(
            String name,
            String description,
            boolean manual,
            List<TaskEdit> tasks,
            List<RewardEdit> rewards) {}

    Details details() {
        return new Details(
                getName(),
                getDescription(),
                isManual(),
                tasks.stream().map(t -> new TaskEdit(t, t.getName())).toList(),
                rewards.stream().map(r -> new RewardEdit(r, r.getName())).toList());
    }

    /** Retain claim and checklist state on the original objects without reapplying rewards. */
    void restoreDetails(Details saved) {
        name.set(saved.name);
        description.set(saved.description);
        saved.tasks.forEach(t -> t.task.setName(t.name));
        saved.rewards.forEach(r -> r.reward.nameProperty().set(r.name));
        tasks.setAll(saved.tasks.stream().map(TaskEdit::task).toList());
        rewards.setAll(saved.rewards.stream().map(RewardEdit::reward).toList());
        manual.set(saved.manual);
    }

    public UUID getId() {
        return id;
    }

    public String getName() {
        return name.get();
    }

    public StringProperty nameProperty() {
        return name;
    }

    public String getDescription() {
        return description.get();
    }

    public StringProperty descriptionProperty() {
        return description;
    }

    public double getX() {
        return x.get();
    }

    public double getY() {
        return y.get();
    }

    public DoubleProperty xProperty() {
        return x;
    }

    public DoubleProperty yProperty() {
        return y;
    }

    public ObjectBinding<QuestState> stateProperty() {
        return state;
    }

    public ObservableList<Quest> getPrereqs() {
        return prerequisiteView;
    }

    public ObservableList<Subtask> getSubtasks() {
        return taskView;
    }

    public ObservableList<Reward> getRewards() {
        return rewardView;
    }

    // Only Page may create edges after checking membership and reachability.
    void addPrerequisite(Quest q) {
        prerequisites.add(q);
    }

    boolean removePrerequisite(Quest q) {
        return prerequisites.remove(q);
    }

    void clearPrerequisites() {
        prerequisites.clear();
    }

    /** Adding a checklist supersedes any previous manual completion. */
    public void addSubtask(Subtask task) {
        if (tasks.size() >= Limits.MAX_SUBTASKS)
            throw new IllegalStateException("Subtask limit reached.");
        restoreSubtask(task);
    }

    /** Existing saves may contain longer checklists than the editor now permits. */
    public void restoreSubtask(Subtask task) {
        tasks.add(Objects.requireNonNull(task));
        manual.set(false);
    }

    public void removeSubtask(Subtask task) {
        tasks.remove(task);
    }

    public void addReward(Reward reward) {
        if (rewards.size() >= Limits.MAX_REWARDS)
            throw new IllegalStateException("Reward limit reached.");
        if (reward instanceof XP xp && xp.getXpAmount() > Limits.MAX_REWARD_XP)
            throw new IllegalArgumentException("XP reward exceeds the limit.");
        restoreReward(reward);
    }

    /** Preserve previously saved rewards without granting any XP on load. */
    public void restoreReward(Reward reward) {
        rewards.add(Objects.requireNonNull(reward));
    }

    public void removeReward(Reward reward) {
        rewards.remove(reward);
    }

    /** Both row clicks and bulk claims enforce eligibility at the point of mutation. */
    public void claim(Reward reward, UserProfile profile) {
        if (state.get() == QuestState.COMPLETED && rewards.contains(reward)) reward.claim(profile);
    }

    public void claimAll(UserProfile profile) {
        for (Reward r : rewards) claim(r, profile);
    }
}
