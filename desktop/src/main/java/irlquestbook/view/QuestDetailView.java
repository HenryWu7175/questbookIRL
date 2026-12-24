package irlquestbook.view;

import irlquestbook.model.*;
import irlquestbook.shared.Limits;

import javafx.beans.binding.Bindings;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;

/**
 * Modal quest panel. Editing and progression are separate modes for the lifetime of the overlay.
 */
public final class QuestDetailView extends StackPane {
    private final Page page;
    private final HBox content = new HBox();
    private Quest quest;
    private final UserProfile user;
    private final boolean editing;

    public QuestDetailView(StackPane root, Page page, Quest quest, QuestBook book, Runnable close) {
        this.page = page;
        user = book.getProfile();
        editing = book.getEditMode();
        getStyleClass().add("quest-detail");
        maxWidthProperty().bind(root.widthProperty().multiply(.9));
        maxHeightProperty().bind(root.heightProperty().multiply(.9));
        Button exit = new Button("X");
        exit.getStyleClass().addAll("close-btn", "clickable");
        Runnable commit = book.history().beginDetails(page, quest);
        exit.setOnAction(
                e -> {
                    commit.run();
                    close.run();
                });
        StackPane.setAlignment(exit, Pos.TOP_RIGHT);
        getChildren().addAll(content, exit);
        showQuest(quest);
    }

    /** Replace the contents of the same overlay without changing progress or unlocking quests. */
    private void showQuest(Quest selected) {
        quest = selected;
        VBox left = information();
        if (!editing) {
            Label by = new Label("Completed by Anonymous");
            by.visibleProperty()
                    .bind(
                            Bindings.createBooleanBinding(
                                    selected::isCompleted, selected.stateProperty()));
            by.managedProperty().bind(by.visibleProperty());
            left.getChildren().add(by);
        }
        if (editing || !quest.getRewards().isEmpty()) left.getChildren().add(rewards());
        left.getStyleClass().addAll("panel", "l-panel");
        VBox right = tasks();
        if (!editing) {
            HBox navigation = new HBox(8);
            page.previousQuest(quest)
                    .ifPresent(
                            previous ->
                                    navigation
                                            .getChildren()
                                            .add(navigationButton("Previous quest", previous)));
            page.nextQuest(quest)
                    .ifPresent(
                            next ->
                                    navigation
                                            .getChildren()
                                            .add(navigationButton("Next quest", next)));
            if (!navigation.getChildren().isEmpty()) right.getChildren().add(navigation);
        }
        right.getStyleClass().add("panel");
        left.prefWidthProperty().bind(widthProperty().divide(2));
        right.prefWidthProperty().bind(widthProperty().divide(2));
        content.getChildren().setAll(left, right);
    }

    private Button navigationButton(String label, Quest destination) {
        Button action = button(label, () -> showQuest(destination));
        action.setTooltip(new Tooltip(destination.getName()));
        action.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(action, Priority.ALWAYS);
        return action;
    }

    /** Build only the controls needed by the current mode to avoid hidden editor bindings. */
    private VBox information() {
        VBox panel = new VBox(10);
        if (editing) {
            TextField title = new TextField();
            title.textProperty().bindBidirectional(quest.nameProperty());
            EditorLimits.name(title);
            TextArea text = new TextArea();
            text.setWrapText(true);
            text.textProperty().bindBidirectional(quest.descriptionProperty());
            EditorLimits.description(text);
            text.setPrefRowCount(4);
            panel.getChildren().addAll(title, text);
        } else {
            Label description = new Label(quest.getDescription());
            description.setWrapText(true);
            ScrollPane scroll = new ScrollPane(description);
            scroll.setFitToWidth(true);
            scroll.setPrefHeight(100);
            panel.getChildren().addAll(new Label(quest.getName()), scroll);
        }
        panel.getChildren().getFirst().getStyleClass().add("detail-name");
        return panel;
    }

    /** Use the same scroll and action layout for tasks and rewards. */
    private VBox section(String title, VBox rows) {
        Label heading = new Label(title);
        heading.getStyleClass().add("section-header");
        ScrollPane scroll = new ScrollPane(rows);
        scroll.setFitToWidth(true);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        VBox section = new VBox(10, heading, scroll);
        VBox.setVgrow(section, Priority.ALWAYS);
        return section;
    }

    private Button button(String title, Runnable action) {
        Button button = new Button(title);
        button.getStyleClass().addAll("generic-btn", "clickable");
        button.setOnAction(e -> action.run());
        return button;
    }

    /** Offer manual completion only when there is no checklist to drive progress. */
    private VBox tasks() {
        VBox rows = new VBox(10), panel = section("Tasks", rows);
        quest.getSubtasks().forEach(task -> addTask(rows, task));
        if (editing) {
            Button add =
                    button(
                            "Add subtask",
                            () -> {
                                Subtask task = new Subtask("");
                                quest.addSubtask(task);
                                addTask(rows, task);
                            });
            add.disableProperty()
                    .bind(
                            Bindings.size(quest.getSubtasks())
                                    .greaterThanOrEqualTo(Limits.MAX_SUBTASKS));
            panel.getChildren().add(add);
        } else if (quest.getSubtasks().isEmpty()) {
            panel.getChildren().add(completionButton(quest));
        }
        return panel;
    }

    /** Keep one action in place as completion changes, even for quests without rewards. */
    private Button completionButton(Quest selected) {
        Button action =
                button(
                        "",
                        () -> {
                            if (selected.isCompleted()) selected.undoCompletion();
                            else selected.complete();
                        });
        action.textProperty()
                .bind(
                        Bindings.createStringBinding(
                                () -> selected.isCompleted() ? "Undo completion" : "Complete quest",
                                selected.stateProperty()));
        action.disableProperty()
                .bind(
                        selected.stateProperty()
                                .isEqualTo(QuestState.LOCKED)
                                .or(
                                        selected.hasClaimedRewardProperty()
                                                .and(
                                                        selected.stateProperty()
                                                                .isNotEqualTo(
                                                                        QuestState.AVAILABLE))));
        return action;
    }

    private void addTask(VBox rows, Subtask task) {
        rows.getChildren()
                .add(
                        new EditableRow(
                                task.nameProperty(),
                                task.completedProperty(),
                                task.completedProperty()
                                        .and(quest.hasClaimedRewardProperty())
                                        .or(quest.stateProperty().isEqualTo(QuestState.LOCKED)),
                                editing,
                                () -> quest.toggleSubtask(task),
                                () -> quest.removeSubtask(task)));
    }

    /** Individual and bulk actions share the same eligibility checks in the quest model. */
    private VBox rewards() {
        VBox rows = new VBox(10), panel = section("Rewards", rows);
        panel.getStyleClass().add("reward-box");
        quest.getRewards().forEach(r -> addReward(rows, r));
        if (editing) {
            Spinner<Integer> amount = new Spinner<>(1, Limits.MAX_REWARD_XP, 10);
            amount.setPrefWidth(110);
            HBox actions =
                    new HBox(
                            5,
                            button("Add reward", () -> createReward(rows, new Reward(""))),
                            button(
                                    "Add XP",
                                    () ->
                                            createReward(
                                                    rows,
                                                    new XP(
                                                            amount.getValue() + " XP",
                                                            amount.getValue(),
                                                            false))),
                            amount);
            actions.disableProperty()
                    .bind(
                            Bindings.size(quest.getRewards())
                                    .greaterThanOrEqualTo(Limits.MAX_REWARDS));
            panel.getChildren().add(actions);
        } else {
            Button claim = button("Claim all rewards", () -> quest.claimAll(user));
            claim.disableProperty().bind(quest.stateProperty().isNotEqualTo(QuestState.COMPLETED));
            panel.getChildren().add(claim);
        }
        return panel;
    }

    private void createReward(VBox rows, Reward r) {
        quest.addReward(r);
        addReward(rows, r);
    }

    private void addReward(VBox rows, Reward r) {
        rows.getChildren()
                .add(
                        new EditableRow(
                                r.nameProperty(),
                                r.claimedProperty(),
                                r.claimedProperty()
                                        .or(
                                                quest.stateProperty()
                                                        .isNotEqualTo(QuestState.COMPLETED)),
                                editing,
                                () -> quest.claim(r, user),
                                () -> quest.removeReward(r)));
    }
}
