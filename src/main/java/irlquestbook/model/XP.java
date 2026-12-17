package irlquestbook.model;

import java.util.UUID;

/** Experience award whose amount survives saving independently of the display name. */
public final class XP extends Reward {
    public static final int MAX_AMOUNT = 100_000;
    private final int amount;

    public XP(String name, int amount, boolean claimed) {
        this(UUID.randomUUID(), name, amount, claimed, MAX_AMOUNT);
    }

    /** Only persisted rewards may exceed the current editor maximum. */
    public static XP restore(String name, int amount, boolean claimed) {
        return restore(UUID.randomUUID(), name, amount, claimed);
    }

    public static XP restore(UUID id, String name, int amount, boolean claimed) {
        return new XP(id, name, amount, claimed, Integer.MAX_VALUE);
    }

    private XP(UUID id, String name, int amount, boolean claimed, int maximum) {
        super(id, name, claimed);
        if (amount <= 0 || amount > maximum)
            throw new IllegalArgumentException("XP must be between 1 and " + maximum);
        this.amount = amount;
    }

    public int getXpAmount() {
        return amount;
    }

    @Override
    protected void apply(UserProfile user) {
        user.addXP(amount);
    }
}
