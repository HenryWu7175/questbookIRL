package irlquestbook.model;

/** Priority labels reserved for quest categorization. */
public enum Tag {
    HIGH_PRIORITY("High Priority"),
    MEDIUM_PRIORITY("Medium Priority"),
    LOW_PRIORITY("Low Priority");

    private final String displayName;

    Tag(String displayName) {
        this.displayName = displayName;
    }

    @Override
    public String toString() {
        return displayName;
    }
}
