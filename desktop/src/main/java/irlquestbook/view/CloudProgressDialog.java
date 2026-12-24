package irlquestbook.view;

import irlquestbook.model.Quest;
import irlquestbook.model.QuestState;
import irlquestbook.shared.CloudPage.*;

import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

import java.util.UUID;

/** Shows one revision and returns a command. The server decides whether it can commit. */
final class CloudProgressDialog extends Dialog<Command> {
    private final Snapshot saved;
    private final Node quest;
    private final VBox body = new VBox(10);

    CloudProgressDialog(Window parent, Snapshot saved, Node quest, Quest model, boolean editor) {
        this.saved = saved;
        this.quest = quest;
        initOwner(parent);
        setTitle("Quest progress");
        setHeaderText(quest.name());
        getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        setResultConverter(button -> null);
        body.setPadding(new Insets(12));
        boolean locked = model.stateProperty().get() == QuestState.LOCKED;
        boolean done =
                quest.tasks().isEmpty()
                        ? quest.manual()
                        : quest.tasks().stream().allMatch(Task::completed);
        boolean anyClaim = quest.rewards().stream().anyMatch(Reward::claimed);
        boolean mine = saved.progress() != null && saved.progress().mine().contains(quest.id());
        boolean canAct = editor && !locked && saved.progress() != null;
        if (!quest.description().isBlank()) label(quest.description());
        if (locked) label("Finish prerequisites to unlock this quest.");
        if (done) {
            String recipient =
                    mine
                            ? "You"
                            : saved.progress() == null
                                    ? "Anonymous"
                                    : saved.progress()
                                            .completedBy()
                                            .getOrDefault(quest.id(), "Anonymous");
            label("Completed by " + recipient);
            if (anyClaim) label("Completion is locked because a reward was claimed.");
        }
        if (quest.tasks().isEmpty()) {
            if (canAct && !anyClaim)
                action(
                        done ? "Undo completion" : "Complete quest",
                        done ? Action.REOPEN : Action.COMPLETE,
                        null);
        } else {
            label("Tasks");
            for (Task task : quest.tasks()) {
                CheckBox box = new CheckBox(task.name());
                box.setMnemonicParsing(false);
                box.setWrapText(true);
                box.setSelected(task.completed());
                box.setDisable(!canAct || (task.completed() && anyClaim));
                box.setOnAction(
                        e -> submit(task.completed() ? Action.UNCHECK : Action.CHECK, task.id()));
                body.getChildren().add(box);
            }
        }
        if (!done || mine) {
            if (!quest.rewards().isEmpty()) label("Rewards");
            for (Reward reward : quest.rewards()) {
                String description = reward.name() + " · " + reward.xp() + " XP";
                if (canAct && done && mine && !reward.claimed())
                    action("Claim " + description, Action.CLAIM, reward.id());
                else label(description + (reward.claimed() ? " · Claimed" : ""));
            }
            if (canAct && done && mine && quest.rewards().stream().anyMatch(r -> !r.claimed()))
                action("Claim all rewards", Action.CLAIM_ALL, null);
        }
        ScrollPane scroll = new ScrollPane(body);
        scroll.setFitToWidth(true);
        scroll.setPrefViewportWidth(400);
        scroll.setPrefViewportHeight(335);
        getDialogPane().setContent(scroll);
    }

    /** Discussions are available even on locked quests and to read-only viewers. */
    void addComments(java.util.function.Consumer<Window> open) {
        var button = new Button("Quest comments");
        button.setOnAction(e -> open.accept(button.getScene().getWindow()));
        body.getChildren().add(0, button);
    }

    private void label(String text) {
        Label label = new Label(text);
        label.setMnemonicParsing(false);
        label.setWrapText(true);
        body.getChildren().add(label);
    }

    private void action(String name, Action action, UUID target) {
        Button button = new Button(name);
        button.setMnemonicParsing(false);
        button.setWrapText(true);
        button.setOnAction(e -> submit(action, target));
        body.getChildren().add(button);
    }

    private void submit(Action action, UUID target) {
        setResult(new Command(saved.revision(), quest.id(), action, target));
        close();
    }
}
