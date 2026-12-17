package irlquestbook.service;

import irlquestbook.model.QuestBook;

import java.io.IOException;
import java.util.Optional;

/** Guest pages are committed together so progress and XP always belong to the same revision. */
public interface PageRepository {
    Optional<QuestBook> load() throws IOException;

    void save(BookData snapshot) throws IOException;
}
