package irlquestbook.shared;

import java.util.UUID;

/** Cooperative policy for the future API. Local quest rewards retain their existing behavior. */
public final class CooperativeRewards {
    private CooperativeRewards() {}

    /** The authenticated completer alone may receive the entire reward once. */
    public static boolean canClaim(UUID actor, UUID completedBy, boolean alreadyClaimed) {
        return actor != null && actor.equals(completedBy) && !alreadyClaimed;
    }

    /** Check after authorizing the editor, including when unchecking a final subtask. */
    public static boolean canReopen(boolean anyClaim) {
        return !anyClaim;
    }
}
