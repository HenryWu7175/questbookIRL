package irlquestbook.service;

import irlquestbook.model.*;

import java.util.*;

/** Read the current profile snapshot without exposing session credentials to persistence. */
public interface AccountService {
    record Profile(
            String name,
            UserProfile.Avatar avatar,
            long xp,
            int pages,
            long quests,
            long completed) {}

    Profile profile(Optional<UUID> user);

    static AccountService local(QuestBook book) {
        return user -> {
            if (user.isPresent())
                throw new IllegalStateException(
                        "A local profile cannot stand in for a cloud account");
            var player = book.getProfile();
            long count = 0, completed = 0;
            for (Page page : book.getPages())
                for (Quest quest : page.getQuests()) {
                    count++;
                    if (quest.isCompleted()) completed++;
                }
            return new Profile(
                    player.getUsername(),
                    player.avatarProperty().get(),
                    player.getTotalXP(),
                    book.getPages().size(),
                    count,
                    completed);
        };
    }
}
