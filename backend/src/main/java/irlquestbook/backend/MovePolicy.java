package irlquestbook.backend;

import irlquestbook.shared.MoveQuestCommand;
import irlquestbook.shared.PageAccess;

import java.util.UUID;

/**
 * Preflight for a move against server-resolved access and the current stored quest. The persistence
 * layer must also check the revision atomically when committing the move.
 */
final class MovePolicy {
    enum Decision {
        ALLOWED,
        FORBIDDEN,
        STALE
    }

    private MovePolicy() {}

    static Decision check(
            MoveQuestCommand move, PageAccess access, UUID pageId, UUID questId, long version) {
        if (access.scope() == PageAccess.Scope.LOCAL
                || !access.role().canEdit()
                || !move.pageId().equals(pageId)
                || !move.questId().equals(questId)) return Decision.FORBIDDEN;
        return move.expectedVersion() == version ? Decision.ALLOWED : Decision.STALE;
    }
}
