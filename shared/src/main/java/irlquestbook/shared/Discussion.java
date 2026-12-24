package irlquestbook.shared;

import java.util.*;

/**
 * Comments use page-scoped authorization. Public responses omit account IDs and email addresses.
 */
public final class Discussion {
    private Discussion() {}

    public static final int MAX_LENGTH = 2000;
    public static final int BATCH_SIZE = 30;

    public record Post(UUID id, UUID questId, String text) {}

    public record Comment(
            UUID id,
            long ordinal,
            UUID questId,
            String author,
            String text,
            String createdAt,
            boolean mine,
            boolean unread,
            boolean canDelete) {}

    public record Batch(List<Comment> items, boolean more, boolean canPost) {}

    public record Seen(List<UUID> ids) {}
}
