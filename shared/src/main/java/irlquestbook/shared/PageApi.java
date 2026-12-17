package irlquestbook.shared;

import java.util.*;

/** JSON request and response shapes for the first page API. */
public final class PageApi {
    private PageApi() {}

    public record CreatePage(String name) {}

    public record CreateQuest(
            String name, String description, Double x, Double y, Long expectedVersion) {}

    public record Summary(UUID id, String name, long revision) {}

    public record Marker(
            UUID id, String name, String description, double x, double y, long revision) {}

    public record Snapshot(Summary page, List<Marker> quests) {
        public Snapshot {
            quests = List.copyOf(quests);
        }
    }

    public record MoveResult(UUID operationId, UUID questId, long revision) {}

    public record ErrorBody(String code, String message) {}
}
