package irlquestbook.backend;

import static irlquestbook.backend.MovePolicy.Decision.*;

import static org.junit.jupiter.api.Assertions.*;

import irlquestbook.shared.*;
import irlquestbook.shared.PageAccess.*;

import org.junit.jupiter.api.Test;

import java.util.UUID;

class MovePolicyTest {
    private final UUID page = UUID.randomUUID(), quest = UUID.randomUUID();
    private final MoveQuestCommand move =
            new MoveQuestCommand(UUID.randomUUID(), page, quest, 7, 21, -50);

    @Test
    void onlyCurrentMovesForTheResolvedQuestAreAllowed() {
        var editor = new PageAccess(Scope.SHARED, Role.EDITOR, Visibility.RESTRICTED);
        assertEquals(ALLOWED, MovePolicy.check(move, editor, page, quest, 7));
        assertEquals(STALE, MovePolicy.check(move, editor, page, quest, 8));
        assertEquals(FORBIDDEN, MovePolicy.check(move, editor, quest, page, 7));
        assertEquals(FORBIDDEN, MovePolicy.check(move, editor, page, UUID.randomUUID(), 7));
    }

    @Test
    void localOwnershipAndReadAccessCannotAuthorizeCloudWrites() {
        var local = new PageAccess(Scope.LOCAL, Role.OWNER, Visibility.RESTRICTED);
        assertEquals(FORBIDDEN, MovePolicy.check(move, local, page, quest, 7));
        for (Role role : new Role[] {Role.COMMENTER, Role.VIEWER}) {
            var member = new PageAccess(Scope.SHARED, role, Visibility.ANYONE_WITH_LINK);
            assertEquals(FORBIDDEN, MovePolicy.check(move, member, page, quest, 7));
        }
    }

    @Test
    void invalidCoordinatesAndVersionsAreRejected() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new MoveQuestCommand(UUID.randomUUID(), page, quest, -1, 0, 0));
        assertThrows(
                IllegalArgumentException.class,
                () -> new MoveQuestCommand(UUID.randomUUID(), page, quest, 0, Double.NaN, 0));
    }
}
