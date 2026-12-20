package irlquestbook.shared;

/** Public profile summary, independent of credentials and JavaFX bindings. */
public record Profile(String name, Avatar avatar, long xp, int pages, long quests, long completed) {
    public enum Avatar {
        USER,
        STAR,
        COMPASS,
        HEART,
        AWARD
    }
}
