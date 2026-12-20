package irlquestbook.view;

import irlquestbook.service.AuthService;

import javafx.animation.PauseTransition;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.layout.StackPane;
import javafx.util.Duration;

/**
 * Show fresh session updates above the content without changing its layout or intercepting clicks.
 */
final class AccountNotice extends Label {
    private final PauseTransition timeout = new PauseTransition(Duration.seconds(10));

    AccountNotice(StackPane view, AuthService auth, Runnable render) {
        getStyleClass().add("account-notice");
        setWrapText(true);
        setMaxWidth(440);
        setMouseTransparent(true);
        setVisible(false);
        StackPane.setAlignment(this, Pos.BOTTOM_CENTER);
        StackPane.setMargin(this, new Insets(20));
        view.getChildren().add(this);
        timeout.setOnFinished(event -> dismiss());
        // Only session events should trigger notifications. Navigation also calls render().
        view.sceneProperty()
                .addListener(
                        (observable, previous, current) -> {
                            if (current == null) {
                                auth.listen(null);
                                dismiss();
                            } else {
                                auth.listen(
                                        () -> {
                                            render.run();
                                            if (!auth.message().isBlank()) {
                                                setText(auth.message());
                                                setVisible(true);
                                                timeout.playFromStart();
                                            }
                                        });
                            }
                        });
    }

    private void dismiss() {
        timeout.stop();
        setVisible(false);
        setText("");
    }
}
