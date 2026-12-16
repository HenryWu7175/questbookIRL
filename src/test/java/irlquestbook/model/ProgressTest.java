package irlquestbook.model;

import static irlquestbook.model.QuestState.*;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

/** Exercises live bindings, including changes made after the initial state was read. */
class ProgressTest {
    @Test
    void starterBookHasOnePlayableChain() {
        QuestBook book = QuestBook.starterBook();
        assertEquals(1, book.getPages().size());
        Page starter = book.getPages().getFirst();
        assertEquals("myquests", starter.getName());
        var quests = starter.getQuests();
        assertEquals(4, quests.size());
        for (int i = 0; i < quests.size(); i++) {
            Quest current = quests.get(i);
            assertEquals(AVAILABLE, current.stateProperty().get());
            if (i + 1 < quests.size()) {
                Quest next = quests.get(i + 1);
                assertEquals(java.util.List.of(current), next.getPrereqs());
                assertEquals(LOCKED, next.stateProperty().get());
            }
            if (current.getSubtasks().isEmpty()) current.complete();
            else current.getSubtasks().forEach(t -> t.setCompleted(true));
            assertEquals(
                    current.getRewards().isEmpty() ? CLAIMED : COMPLETED,
                    current.stateProperty().get());
            current.claimAll(book.getProfile());
            assertEquals(CLAIMED, current.stateProperty().get());
        }
        assertEquals(35, book.getProfile().getTotalXP());
    }

    private final Page page = new Page();
    private final Quest a = page.createQuest(0, 0);
    private final Quest b = page.createQuest(40, 0);

    @Test
    void completionUnlocksDependents() {
        Subtask task = new Subtask("Read");
        a.addSubtask(task);
        a.addReward(new Reward("Break"));
        b.addSubtask(new Subtask("Write"));
        page.connect(a, b);
        assertEquals(AVAILABLE, a.stateProperty().get());
        assertEquals(LOCKED, b.stateProperty().get());
        task.setCompleted(true);
        assertEquals(COMPLETED, a.stateProperty().get());
        assertEquals(AVAILABLE, b.stateProperty().get());
    }

    @Test
    void emptyQuestNeedsExplicitCompletion() {
        assertEquals(AVAILABLE, a.stateProperty().get());
    }

    @Test
    void completedChecklistWithoutRewardsIsFinished() {
        Subtask task = new Subtask("Read");
        a.addSubtask(task);
        task.setCompleted(true);
        assertEquals(CLAIMED, a.stateProperty().get());
    }

    @Test
    void removingLastUnclaimedRewardRestoresGreen() {
        a.complete();
        assertEquals(CLAIMED, a.stateProperty().get());
        Reward reward = new Reward("Break");
        a.addReward(reward);
        assertEquals(COMPLETED, a.stateProperty().get());
        a.removeReward(reward);
        assertEquals(CLAIMED, a.stateProperty().get());
    }

    @Test
    void deletedSourceCannotBeReconnected() {
        page.removeQuest(a);
        page.connect(a, b);
        assertTrue(b.getPrereqs().isEmpty());
    }
}
