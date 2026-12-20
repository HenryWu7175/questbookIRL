package irlquestbook.shared;

/** Validation and progression constants shared by local and hosted books. */
public final class Limits {
    private Limits() {}

    public static final int MAX_NAME = 150;
    public static final int MAX_DESCRIPTION = 10_000;
    public static final int MAX_QUESTS = 1_000;
    public static final int MAX_PREREQUISITES = 50;
    public static final int MAX_SUBTASKS = 100;
    public static final int MAX_REWARDS = 50;
    public static final int MAX_REWARD_XP = 100_000;
    public static final int XP_PER_LEVEL = 100;

    public static final int MAX_BYTES = 5_000_000;
    public static final int MAX_DEPTH = 32;
    public static final int MAX_PAGES = 100;
    public static final int MAX_TOTAL_QUESTS = 5_000;
    public static final int MAX_JSON_VALUES = 250_000;
    public static final int MAX_FIELD_LENGTH = 128;
}
