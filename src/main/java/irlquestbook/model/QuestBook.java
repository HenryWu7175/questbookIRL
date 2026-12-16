package irlquestbook.model;

import javafx.beans.property.*;
import javafx.collections.*;

import java.util.*;

/** Ordered pages and profile shared by the views. Tool selection is session-only. */
public final class QuestBook {
    private final ObservableList<Page> pages = FXCollections.observableArrayList();
    private final ObservableList<Page> view = FXCollections.unmodifiableObservableList(pages);
    private final BooleanProperty editMode = new SimpleBooleanProperty();
    private final EditHistory history = new EditHistory(this);

    public EditHistory history() {
        return history;
    }

    private final ObjectProperty<Tool> tool = new SimpleObjectProperty<>(Tool.NORMAL);
    private final UserProfile profile;

    public QuestBook() {
        this(new UserProfile("Player", 0));
    }

    /** New users and unsaved demo sessions start with the same interactive walkthrough. */
    public static QuestBook starterBook() {
        QuestBook book = new QuestBook();
        book.addStarterQuestline();
        return book;
    }

    /**
     * Reuse the original blank default page during migration. Never mix examples into user work.
     */
    public void addStarterQuestline() {
        Page page =
                pages.stream()
                        .filter(
                                p ->
                                        p.getName().equalsIgnoreCase("My Quests")
                                                || p.getName().equalsIgnoreCase("myquests"))
                        .findFirst()
                        .orElseGet(this::addPage);
        if (!page.getQuests().isEmpty()) return;
        page.setName("myquests");

        Quest start = page.createQuest(80, 135);
        start.nameProperty().set("1. Pick a goal");
        start.descriptionProperty()
                .set(
                        "Choose one thing you want to get done today. Click Complete quest. This"
                                + " square turns green and the next one unlocks.");

        Quest prepare = page.createQuest(210, 205);
        prepare.nameProperty().set("2. Get ready");
        prepare.descriptionProperty()
                .set(
                        "Check both tasks. Light blue means a reward is waiting. Claim your XP here"
                                + " and watch the total in the sidebar.");
        prepare.addSubtask(new Subtask("Gather what you need"));
        prepare.addSubtask(new Subtask("Set a five-minute timer"));
        prepare.addReward(new XP("Preparation bonus (10 XP)", 10, false));

        Quest focus = page.createQuest(340, 275);
        focus.nameProperty().set("3. Work for five minutes");
        focus.descriptionProperty()
                .set(
                        "Work toward your goal until the timer rings. Complete the quest, then"
                                + " claim each reward separately or use Claim all rewards.");
        focus.addReward(new Reward("Take a short break"));
        focus.addReward(new XP("Focus bonus (25 XP)", 25, false));

        Quest create = page.createQuest(470, 345);
        create.nameProperty().set("4. Add your own quest");
        create.descriptionProperty()
                .set(
                        "Close this panel. Click the pencil, choose + and click empty space. Use"
                                + " the pointer to name your quest. Choose Connect and click this"
                                + " square, then yours. Leave edit mode and complete this quest to"
                                + " unlock yours.");
        page.connect(start, prepare);
        page.connect(prepare, focus);
        page.connect(focus, create);
    }

    public QuestBook(UserProfile profile) {
        this.profile = Objects.requireNonNull(profile);
        editMode.addListener(
                (obs, old, editing) -> {
                    if (!editing) setTool(Tool.NORMAL);
                });
    }

    public UserProfile getProfile() {
        return profile;
    }

    public BooleanProperty editModeProperty() {
        return editMode;
    }

    public ObjectProperty<Tool> toolProperty() {
        return tool;
    }

    public boolean getEditMode() {
        return editMode.get();
    }

    public void setEditMode(boolean value) {
        editMode.set(value);
    }

    public Tool getTool() {
        return tool.get();
    }

    public void setTool(Tool value) {
        tool.set(value);
    }

    /** Live, read-only order shared by the sidebar and persistence mapper. */
    public ObservableList<Page> getPages() {
        return view;
    }

    public Page addPage() {
        Page page = new Page();
        addPage(page);
        return page;
    }

    /** Publish an imported page only after all quests and connections have passed validation. */
    public void addPage(Page page) {
        if (pages.contains(page)) throw new IllegalArgumentException("Page already in this book");
        pages.add(Objects.requireNonNull(page));
        history.record(page, () -> pages.remove(page), () -> pages.add(page));
    }

    public void removePage(Page page) {
        int index = pages.indexOf(page);
        if (index < 0) return;
        pages.remove(index);
        history.record(page, () -> pages.add(index, page), () -> pages.remove(page));
    }

    /** Move to a gap in the original list. A permutation keeps each open canvas alive. */
    public boolean movePage(Page page, int gap) {
        int from = pages.indexOf(page);
        if (getEditMode() || from < 0 || gap < 0 || gap > pages.size()) return false;
        int to = gap > from ? gap - 1 : gap;
        if (from == to) return false;
        List<Page> order = new ArrayList<>(pages);
        order.add(to, order.remove(from));
        Map<Page, Integer> positions = new HashMap<>();
        for (int i = 0; i < order.size(); i++) positions.put(order.get(i), i);
        FXCollections.sort(pages, Comparator.comparingInt(positions::get));
        return true;
    }
}
