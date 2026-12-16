package irlquestbook.model;

/** Experience award whose amount survives saving independently of the display name. */
public final class XP extends Reward {
    private final int amount;

    public XP(String name, int amount, boolean claimed) {
        super(name, claimed);
        if (amount <= 0) throw new IllegalArgumentException("XP must be positive");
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
