package irlquestbook.model;

import irlquestbook.shared.Limits;
import irlquestbook.shared.Profile.Avatar;

import javafx.beans.property.*;

import java.util.Objects;

/** Local player preferences and XP. No authentication information belongs in this model. */
public final class UserProfile {

    private final ReadOnlyObjectWrapper<Avatar> avatar = new ReadOnlyObjectWrapper<>(Avatar.USER);
    private String username;
    private final ReadOnlyLongWrapper total = new ReadOnlyLongWrapper();

    public UserProfile(String username, long xp) {
        this(username, xp, Avatar.USER);
    }

    public UserProfile(String username, long xp, Avatar avatar) {
        this.avatar.set(Objects.requireNonNull(avatar));
        this.username = Objects.requireNonNull(username);
        if (xp < 0) throw new IllegalArgumentException("Negative XP");
        total.set(xp);
    }

    public String getUsername() {
        return username;
    }

    public ReadOnlyObjectProperty<Avatar> avatarProperty() {
        return avatar.getReadOnlyProperty();
    }

    public void update(String name, Avatar choice) {
        String value = name.strip();
        if (value.isEmpty() || value.codePointCount(0, value.length()) > Limits.MAX_NAME)
            throw new IllegalArgumentException("Invalid display name");
        Objects.requireNonNull(choice);
        username = value;
        avatar.set(choice);
    }

    public long getTotalXP() {
        return total.get();
    }

    public ReadOnlyLongProperty totalXPProperty() {
        return total.getReadOnlyProperty();
    }

    public long getLevel() {
        return 1 + getTotalXP() / Limits.XP_PER_LEVEL;
    }

    /** Carry excess XP into the current level, including awards spanning several levels. */
    public long getLevelXP() {
        return getTotalXP() % Limits.XP_PER_LEVEL;
    }

    void addXP(int amount) {
        total.set(Math.addExact(getTotalXP(), amount));
    }
}
