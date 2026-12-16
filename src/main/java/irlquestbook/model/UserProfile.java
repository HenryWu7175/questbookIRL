package irlquestbook.model;

import javafx.beans.property.*;

import java.util.Objects;

/** Persistent player identity and experience. Level one begins at zero XP. */
public final class UserProfile {
    private final String username;
    private final ReadOnlyLongWrapper total = new ReadOnlyLongWrapper();

    public UserProfile(String username, long xp) {
        this.username = Objects.requireNonNull(username);
        if (xp < 0) throw new IllegalArgumentException("Negative XP");
        total.set(xp);
    }

    public String getUsername() {
        return username;
    }

    public long getTotalXP() {
        return total.get();
    }

    public ReadOnlyLongProperty totalXPProperty() {
        return total.getReadOnlyProperty();
    }

    public long getLevel() {
        return 1 + getTotalXP() / 100;
    }

    void addXP(int amount) {
        total.set(Math.addExact(getTotalXP(), amount));
    }
}
