package irlquestbook.model;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

/** Graph ownership and reward invariants shared by the editor and loader. */
class GraphTest {
    private final QuestBook book = new QuestBook();
    private final Page page = book.addPage();
    private final Quest a = page.createQuest(0, 0),
            b = page.createQuest(40, 0),
            c = page.createQuest(80, 0);

    @Test
    void rejectsInvalidEdges() {
        assertFalse(page.connect(a, a));
        assertFalse(page.connect(book.addPage().createQuest(0, 0), a));
        assertTrue(page.connect(a, b));
        assertFalse(page.connect(a, b));
        assertTrue(page.connect(b, c));
        assertFalse(page.connect(c, a));
        assertFalse(page.connect(b, a));
        assertTrue(page.disconnect(a, b));
        assertFalse(page.disconnect(a, b));
    }

    @Test
    void removalClearsBothDirections() {
        page.connect(a, b);
        page.connect(b, c);
        page.removeQuest(b);
        assertTrue(c.getPrereqs().isEmpty());
        assertTrue(b.getPrereqs().isEmpty());
        assertEquals(QuestState.AVAILABLE, c.stateProperty().get());
    }

    @Test
    void listsAreReadOnlyAndOrdered() {
        Page second = book.addPage();
        assertSame(second, book.getPages().get(1));
        assertThrows(UnsupportedOperationException.class, () -> book.getPages().clear());
        assertThrows(UnsupportedOperationException.class, () -> page.getQuests().clear());
        assertThrows(UnsupportedOperationException.class, () -> b.getPrereqs().add(a));
        assertThrows(
                UnsupportedOperationException.class,
                () -> a.getSubtasks().add(new Subtask("test")));
        assertThrows(
                UnsupportedOperationException.class, () -> a.getRewards().add(new Reward("test")));
    }

    @Test
    void undoRelocksDependentsUntilCompletedAgain() {
        page.connect(a, b);
        page.connect(b, c);
        a.complete();
        b.complete();
        assertEquals(QuestState.AVAILABLE, c.stateProperty().get());
        a.undoCompletion();
        assertEquals(QuestState.AVAILABLE, a.stateProperty().get());
        assertEquals(QuestState.LOCKED, b.stateProperty().get());
        assertEquals(QuestState.LOCKED, c.stateProperty().get());
        a.complete();
        assertEquals(QuestState.AVAILABLE, c.stateProperty().get());
    }

    @Test
    void firstClaimPreventsManualAndChecklistUndo() {
        for (Quest q : java.util.List.of(a, b)) {
            q.addReward(new XP("Bonus", 10, false));
            q.addReward(new Reward("Second"));
        }
        a.complete();
        a.claim(a.getRewards().getFirst(), book.getProfile());
        a.undoCompletion();
        assertTrue(a.isCompleted());
        Subtask task = new Subtask("Read");
        b.addSubtask(task);
        b.toggleSubtask(task);
        b.claim(b.getRewards().getFirst(), book.getProfile());
        b.toggleSubtask(task);
        assertTrue(task.getCompleted());
        assertEquals(20, book.getProfile().getTotalXP());
    }

    @Test
    void claimsRespectLocksAndDoNotDoublePay() {
        UserProfile user = book.getProfile();
        Reward xp = new XP("Study", 100, false);
        b.addReward(xp);
        b.addReward(new XP("Bonus", 25, false));
        page.connect(a, b);
        b.complete();
        b.claimAll(user);
        assertEquals(0, user.getTotalXP());
        a.complete();
        b.complete();
        b.claim(xp, user);
        b.claim(xp, user);
        assertEquals(100, user.getTotalXP());
        assertEquals(2, user.getLevel());
        b.claimAll(user);
        b.claimAll(user);
        assertEquals(125, user.getTotalXP());
        assertEquals(QuestState.CLAIMED, b.stateProperty().get());
        page.connect(b, c);
        assertEquals(QuestState.AVAILABLE, c.stateProperty().get());
    }
}
