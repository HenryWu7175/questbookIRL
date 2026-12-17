package irlquestbook.service;

import static org.junit.jupiter.api.Assertions.*;

import irlquestbook.model.*;
import irlquestbook.service.SharingService.*;

import org.junit.jupiter.api.Test;

import java.util.*;

/** Verify the desktop's permission and reward rules without a provider or database. */
class AccountPolicyTest {
    @Test
    void anonymousLinksAreReadOnlyAndOwnershipCannotBeGranted() {
        for (Role role : List.of(Role.VIEWER, Role.COMMENTER, Role.EDITOR)) {
            assertTrue(Visibility.RESTRICTED.linkAccess(role, true).isEmpty());
            assertTrue(Visibility.RESTRICTED.linkAccess(role, false).isEmpty());
            assertEquals(
                    Role.VIEWER, Visibility.ANYONE_WITH_LINK.linkAccess(role, false).orElseThrow());
            assertEquals(role, Visibility.ANYONE_WITH_LINK.linkAccess(role, true).orElseThrow());
            assertFalse(new Access(Scope.SHARED, role, Visibility.RESTRICTED).canManage());
        }
        assertThrows(
                IllegalArgumentException.class,
                () -> Visibility.ANYONE_WITH_LINK.linkAccess(Role.OWNER, true));
        assertTrue(new Access(Scope.OWNED, Role.OWNER, Visibility.RESTRICTED).canManage());
        assertFalse(SharingService.LOCAL.access(UUID.randomUUID()).canManage());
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

    @Test
    void guestStatsNeverSubstituteForAnAuthenticatedIdentity() {
        QuestBook book = new QuestBook();
        Quest quest = book.addPage().createQuest(40, 50);
        quest.addReward(new XP("Bonus", 25, false));
        quest.complete();
        AccountService accounts = AccountService.local(book);
        assertTrue(AuthService.OFFLINE.currentUser().isEmpty());
        assertEquals(1, accounts.profile(Optional.empty()).completed());
        quest.claimAll(book.getProfile());
        assertEquals(25, accounts.profile(Optional.empty()).xp());
        assertThrows(
                IllegalStateException.class,
                () -> accounts.profile(Optional.of(UUID.randomUUID())));
    }
}
