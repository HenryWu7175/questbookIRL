package irlquestbook.model;

/** Recurrence choices reserved for reminders. The display name is suitable for a selector. */
public enum Frequency {
    NONE("None"),
    ONCE("Once"),
    HOURLY("Hourly"),
    DAILY("Daily"),
    WEEKLY("Weekly"),
    MONTHLY("Monthly");

    private final String displayName;

    Frequency(String displayName) {
        this.displayName = displayName;
    }

    @Override
    public String toString() {
        return displayName;
    }
}
