package irlquestbook.shared;

import static org.junit.jupiter.api.Assertions.*;

import irlquestbook.shared.CloudPage.Node;

import org.junit.jupiter.api.Test;

import java.util.*;

class PageDeltaTest {
    private final UUID page = UUID.randomUUID(), a = UUID.randomUUID(), b = UUID.randomUUID();

    private Node node(UUID id, double x, boolean complete, UUID... parents) {
        return new Node(
                id, "Task", "", x, 1d, complete, List.of(parents), List.of(), List.of(), null);
    }

    private CloudPage graph(Node... nodes) {
        return new CloudPage(page, "Map", List.of(nodes));
    }

    @Test
    void mergePreservesRemoteProgressAndAdditions() {
        var old = graph(node(a, 0, false));
        var draft = graph(node(a, 1, false));
        var remote = graph(node(a, 0, true), node(b, 0, false, a));
        var merged = PageDelta.between(old, draft).apply(remote);
        assertEquals(graph(node(a, 1, true), node(b, 0, false, a)), merged);
        assertEquals(remote, PageDelta.between(draft, old).apply(merged));
    }

    @Test
    void overlappingMovesAndDeletedQuestsConflict() {
        var old = graph(node(a, 0, false));
        var move = PageDelta.between(old, graph(node(a, 5, false)));
        assertThrows(PageDelta.Conflict.class, () -> move.apply(graph(node(a, 2, false))));
        assertThrows(PageDelta.Conflict.class, () -> move.apply(graph()));
        assertThrows(
                PageDelta.Conflict.class,
                () -> PageDelta.between(old, graph()).apply(graph(node(a, 0, true))));
    }

    @Test
    void concurrentEdgesCannotCreateCyclesOrReferenceRemovedParents() {
        var old = graph(node(a, 0, false), node(b, 0, false));
        var edge = PageDelta.between(old, graph(node(a, 0, false, b), node(b, 0, false)));
        assertThrows(
                PageDelta.Conflict.class,
                () -> edge.apply(graph(node(a, 0, false), node(b, 0, false, a))));
        assertThrows(PageDelta.Conflict.class, () -> edge.apply(graph(node(a, 0, false))));
    }
}
