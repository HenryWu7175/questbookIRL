package irlquestbook.model;

/** Derived progression of a quest. Both COMPLETED and CLAIMED satisfy downstream prerequisites. */
public enum QuestState {
    LOCKED,
    AVAILABLE,
    /** Finished with at least one outstanding reward. */
    COMPLETED,
    /** Finished with nothing left to claim, including quests without rewards. */
    CLAIMED
}
