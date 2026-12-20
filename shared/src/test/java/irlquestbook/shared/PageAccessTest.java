package irlquestbook.shared;

import static org.junit.jupiter.api.Assertions.*;

import irlquestbook.shared.PageAccess.*;

import org.junit.jupiter.api.Test;

import java.util.*;

class PageAccessTest {
    @Test
    void anonymousLinksAreReadOnlyAndOwnershipCannotBeGranted() {
        for (Role role : List.of(Role.VIEWER, Role.COMMENTER, Role.EDITOR)) {
            assertTrue(Visibility.RESTRICTED.linkAccess(role, true).isEmpty());
            assertTrue(Visibility.RESTRICTED.linkAccess(role, false).isEmpty());
            assertEquals(
                    Role.VIEWER, Visibility.ANYONE_WITH_LINK.linkAccess(role, false).orElseThrow());
            assertEquals(role, Visibility.ANYONE_WITH_LINK.linkAccess(role, true).orElseThrow());
            assertFalse(new PageAccess(Scope.SHARED, role, Visibility.RESTRICTED).canManage());
        }
        assertThrows(
                IllegalArgumentException.class,
                () -> Visibility.ANYONE_WITH_LINK.linkAccess(Role.OWNER, true));
        assertTrue(new PageAccess(Scope.OWNED, Role.OWNER, Visibility.RESTRICTED).canManage());
        assertFalse(new PageAccess(Scope.LOCAL, Role.OWNER, Visibility.RESTRICTED).canManage());
        assertFalse(Role.VIEWER.canComment());
        assertTrue(Role.COMMENTER.canComment());
        assertFalse(Role.COMMENTER.canEdit());
        assertTrue(Role.EDITOR.canEdit());
    }

    @Test
    void firstClaimLocksCompletionAndOnlyCompleterIsEligible() {
        UUID finisher = UUID.randomUUID();
        assertTrue(CooperativeRewards.canClaim(finisher, finisher, false));
        assertFalse(CooperativeRewards.canClaim(finisher, finisher, true));
        assertFalse(CooperativeRewards.canClaim(UUID.randomUUID(), finisher, false));
        assertFalse(CooperativeRewards.canClaim(null, null, false));
        assertTrue(CooperativeRewards.canReopen(false));
        assertFalse(CooperativeRewards.canReopen(true));
    }
}
