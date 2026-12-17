package irlquestbook.service;

import static org.junit.jupiter.api.Assertions.*;

import irlquestbook.model.*;

import org.junit.jupiter.api.Test;

import java.util.*;

/** Verify the offline account boundary without a provider or database. */
class AccountPolicyTest {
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
