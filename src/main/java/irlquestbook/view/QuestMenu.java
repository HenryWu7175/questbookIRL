package irlquestbook.view;

import irlquestbook.model.*;

import javafx.scene.control.*;

/** Built on demand so each popup reflects the current lock, completion and reward states. */
final class QuestMenu extends ContextMenu {
    QuestMenu(Quest quest, UserProfile profile, Runnable open) {
        getItems().add(action("Open quest", open));
        if (quest.getSubtasks().isEmpty()) {
            MenuItem progress =
                    quest.isCompleted()
                            ? action("Undo completion", quest::undoCompletion)
                            : action("Complete quest", quest::complete);
            progress.setDisable(
                    quest.stateProperty().get() == QuestState.LOCKED
                            || (quest.isCompleted() && quest.hasClaimedRewardProperty().get()));
            getItems().add(progress);
        }

        var remaining = quest.getRewards().stream().filter(r -> !r.getClaimed()).toList();
        if (remaining.isEmpty()) return;
        boolean eligible = quest.stateProperty().get() == QuestState.COMPLETED;
        getItems().add(new SeparatorMenuItem());
        MenuItem claim =
                action(
                        remaining.size() == 1 ? "Claim reward" : "Claim all rewards",
                        () -> quest.claimAll(profile));
        claim.setDisable(!eligible);
        getItems().add(claim);
        if (remaining.size() > 1) {
            Menu individual = new Menu("Claim a reward");
            for (Reward reward : remaining) {
                String name = reward.getName().isBlank() ? "Unnamed reward" : reward.getName();
                individual.getItems().add(action(name, () -> quest.claim(reward, profile)));
            }
            individual.setDisable(!eligible);
            getItems().add(individual);
        }
    }

    private static MenuItem action(String title, Runnable command) {
        MenuItem item = new MenuItem(title);
        item.setMnemonicParsing(false);
        item.setOnAction(event -> command.run());
        return item;
    }
}
