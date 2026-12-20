package irlquestbook.model;

import javafx.beans.property.*;

import java.util.Objects;
import java.util.UUID;

/** A named, single-use reward. Only the owning quest initiates claims. */
public sealed class Reward permits XP {
    private final UUID id;

    public UUID getId() {
        return id;
    }

    private final ReadOnlyBooleanWrapper claimed = new ReadOnlyBooleanWrapper();
    private final StringProperty name = new SimpleStringProperty();

    public Reward(String name) {
        this(name, false);
    }

    public Reward(String name, boolean claimed) {
        this(UUID.randomUUID(), name, claimed);
    }

    public Reward(UUID id, String name, boolean claimed) {
        this.id = Objects.requireNonNull(id);
        this.name.set(Objects.requireNonNull(name));
        this.claimed.set(claimed);
    }

    public String getName() {
        return name.get();
    }

    public StringProperty nameProperty() {
        return name;
    }

    public boolean getClaimed() {
        return claimed.get();
    }

    public ReadOnlyBooleanProperty claimedProperty() {
        return claimed.getReadOnlyProperty();
    }

    /** Apply the effect before marking success so a failed award remains claimable. */
    final void claim(UserProfile user) {
        if (!getClaimed()) {
            apply(user);
            claimed.set(true);
        }
    }

    /** Ordinary rewards have no numeric effect. */
    protected void apply(UserProfile user) {}
}
