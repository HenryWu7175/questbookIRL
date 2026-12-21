package irlquestbook;

import irlquestbook.model.*;
import irlquestbook.service.*;
import irlquestbook.view.*;

import javafx.application.*;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.Stage;

import java.io.IOException;
import java.nio.file.*;

/** Coordinates startup, recovery and shutdown. Only a successfully opened book may autosave. */
public final class App extends Application {
    private Autosave autosave;
    private CloudAccount cloud;
    private java.nio.channels.FileChannel session;

    @Override
    public void start(Stage stage) {
        boolean check = getParameters().getRaw().contains("--check-startup");
        boolean demo = check || getParameters().getRaw().contains("--demo");
        Path file = Path.of(System.getProperty("user.home"), ".irlquestbook", "questbook.json");
        JsonPersistence store = new JsonPersistence(file);
        QuestBook book;
        try {
            if (demo) {
                book = QuestBook.starterBook();
            } else {
                session = store.lock();
                book = store.load().orElseGet(QuestBook::starterBook);
            }
        } catch (IOException error) {
            showError(
                    "Could not open "
                            + file
                            + ". Close any other copy first. If the save is damaged, back it up"
                            + " before restoring or renaming it.",
                    error.toString());
            Platform.exit();
            return;
        }
        StackPane root = new StackPane(), overlay = new StackPane();
        overlay.setPickOnBounds(false);
        AccountService guest = AccountService.local(book);
        DesktopSettings settings;
        try {
            settings =
                    demo
                            ? new DesktopSettings()
                            : new DesktopSettings(file.resolveSibling("settings.properties"));
        } catch (IOException error) {
            showError(
                    "Settings are unavailable. Changes will last for this session only.",
                    error.toString());
            settings = new DesktopSettings();
        }
        if (!demo) cloud = CloudAccount.configured(guest, getHostServices()::showDocument);
        QuestBookView view =
                new QuestBookView(
                        book,
                        getHostServices()::showDocument,
                        (page, q) -> {
                            Region scrim = new Region();
                            scrim.setStyle("-fx-background-color: rgba(0,0,0,0.4);");
                            QuestDetailView details =
                                    new QuestDetailView(
                                            root,
                                            page,
                                            q,
                                            book,
                                            () -> overlay.getChildren().clear());
                            overlay.getChildren().setAll(scrim, details);
                        },
                        cloud == null ? AuthService.OFFLINE : cloud,
                        cloud == null ? guest : cloud,
                        SharingService.LOCAL,
                        settings);
        view.disableProperty()
                .bind(javafx.beans.binding.Bindings.isNotEmpty(overlay.getChildren()));
        root.getChildren().addAll(view, overlay);
        Scene scene = new Scene(root, 900, 600);
        scene.getStylesheets().add(getClass().getResource("/style.css").toExternalForm());
        stage.setTitle(demo ? "IRL Quest Book (unsaved demo)" : "IRL Quest Book");
        stage.setMinWidth(800);
        stage.setMinHeight(550);
        stage.setScene(scene);
        if (!demo) {
            autosave =
                    new Autosave(
                            book,
                            store,
                            message ->
                                    Platform.runLater(
                                            () ->
                                                    showError(
                                                            "Autosave failed. Retrying changes to "
                                                                    + file,
                                                            message)));
            autosave.start();
            stage.setOnCloseRequest(
                    event -> {
                        try {
                            autosave.flush();
                        } catch (IOException error) {
                            Alert alert =
                                    new Alert(
                                            Alert.AlertType.ERROR,
                                            error.getMessage(),
                                            ButtonType.CANCEL,
                                            ButtonType.YES);
                            alert.setHeaderText(
                                    "Could not save. Exit and discard unsaved changes?");
                            if (alert.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.YES)
                                event.consume();
                        }
                    });
        }
        stage.show();
        // Release checks exercise the real scene, CSS and native libraries without opening a user
        // file.
        if (check) {
            root.applyCss();
            root.layout();
            if (root.lookupAll(".quest").size() != book.getPages().getFirst().getQuests().size())
                throw new IllegalStateException("Demo graph did not render");
            MenuButton account = (MenuButton) root.lookup(".account-menu");
            account.getItems().getFirst().fire();
            root.applyCss();
            root.layout();
            if (root.lookup(".account-view") == null || root.lookup(".account-exit") == null)
                throw new IllegalStateException("Guest account did not render");
            ((Button) root.lookup(".account-exit")).fire();
            account.getItems().get(1).fire();
            root.applyCss();
            root.layout();
            if (root.lookup(".avatar-preview") == null || root.lookup(".account-view") != null)
                throw new IllegalStateException("Guest avatar editor did not render separately");
            ((Button) root.lookup(".account-exit")).fire();
            account.getItems().get(2).fire();
            root.applyCss();
            root.layout();
            if (root.lookup(".settings-view") == null
                    || root.lookup(".settings-navigation") == null)
                throw new IllegalStateException("Settings did not render");
            System.out.println("IRLQuestBook startup OK");
            stage.close();
        }
    }

    private static void showError(String summary, String detail) {
        Alert alert = new Alert(Alert.AlertType.ERROR, detail);
        alert.setHeaderText(summary);
        alert.showAndWait();
    }

    @Override
    public void stop() throws IOException {
        if (cloud != null) cloud.close();
        if (autosave != null) autosave.close();
        if (session != null) session.close();
    }

    /** Entry point shared by the Maven launcher and packaged runtime. */
    public static void main(String[] args) {
        launch(args);
    }
}
