package irlquestbook.shared;

import java.util.Objects;
import java.util.UUID;

/** Absolute coordinates make retries unambiguous. The server resolves the actor and prior state. */
public record MoveQuestCommand(
        UUID operationId, UUID pageId, UUID questId, long expectedVersion, double x, double y) {
    public MoveQuestCommand {
        Objects.requireNonNull(operationId);
        Objects.requireNonNull(pageId);
        Objects.requireNonNull(questId);
        if (expectedVersion < 0) throw new IllegalArgumentException("Invalid revision");
        if (!Double.isFinite(x) || !Double.isFinite(y))
            throw new IllegalArgumentException("Invalid coordinates");
    }
}
