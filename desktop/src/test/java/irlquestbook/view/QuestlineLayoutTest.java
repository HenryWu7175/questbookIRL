package irlquestbook.view;

import static org.junit.jupiter.api.Assertions.*;

import irlquestbook.model.*;
import irlquestbook.service.BookData;

import javafx.geometry.Point2D;

import org.junit.jupiter.api.Test;

import java.util.*;

/** Geometry tests run without starting the JavaFX desktop toolkit. */
class QuestlineLayoutTest {
    @Test
    void formattingKeepsIndividualRootsFixedAcrossBranchesAndMerges() {
        Page page = new Page();
        Quest child = page.createQuest(0, 0);
        Quest first = page.createQuest(-205.5, 120);
        Quest second = page.createQuest(820, 600);
        Quest third = page.createQuest(400, 320);
        Quest joint = page.createQuest(0, 0);
        Quest isolated = page.createQuest(-115.5, 210);
        page.connect(first, child);
        page.connect(second, joint);
        page.connect(third, joint);
        new QuestlineLayout(page).format();
        assertEquals(-205.5, first.getX());
        assertEquals(120, first.getY());
        assertEquals(820, second.getX());
        assertEquals(600, second.getY());
        assertEquals(400, third.getX());
        assertEquals(320, third.getY());
        assertEquals(910, joint.getX());
        assertEquals(460, joint.getY());
        assertEquals(-115.5, isolated.getX());
        assertEquals(210, isolated.getY());
        assertEquals(-115.5, child.getX());
        assertNotEquals(isolated.getY(), child.getY());
    }

    @Test
    void forksAndMergesFormADiamond() {
        Page page = new Page();
        Quest end = page.createQuest(30, 30);
        Quest start = page.createQuest(20, 50);
        Quest a = page.createQuest(10, 0);
        Quest b = page.createQuest(1, 20);
        page.connect(start, a);
        page.connect(start, b);
        page.connect(a, end);
        page.connect(b, end);
        page.createQuest(500, 500);
        QuestlineLayout layout = new QuestlineLayout(page);
        assertEquals(Set.of(start, a, b, end), Set.copyOf(layout.nearest(new Point2D(25, 15))));
        layout.format();
        for (Quest q : page.getQuests())
            for (Quest parent : q.getPrereqs()) {
                assertTrue(q.getX() > parent.getX());
                assertEquals(q.getX() - parent.getX(), Math.abs(q.getY() - parent.getY()));
            }
        assertEquals(start.getY(), end.getY());
    }

    @Test
    void wideBranchesAndDisconnectedQuestlinesAreSeparatedAndStable() {
        QuestBook book = new QuestBook();
        Page page = book.addPage();
        for (int count : new int[] {1, 2, 3, 8, 19}) {
            Quest root = page.createQuest(0, 0);
            for (int i = 0; i < count; i++) {
                Quest child = page.createQuest(0, 0);
                page.connect(root, child);
                page.connect(child, page.createQuest(0, 0));
            }
        }
        new QuestlineLayout(page).format();
        for (Quest q : page.getQuests())
            for (Quest other : page.getQuests()) {
                if (q != other)
                    assertTrue(
                            Math.abs(q.getX() - other.getX()) >= QuestView.SIZE
                                    || Math.abs(q.getY() - other.getY()) >= QuestView.SIZE);
            }
        BookData formatted = BookData.capture(book);
        new QuestlineLayout(page).format();
        assertEquals(formatted, BookData.capture(book));
    }
}
