package irlquestbook.view;

import irlquestbook.model.*;

import javafx.collections.ListChangeListener;
import javafx.scene.control.*;
import javafx.scene.layout.*;

import org.kordamp.ikonli.feather.Feather;
import org.kordamp.ikonli.javafx.FontIcon;

import java.util.*;
import java.util.function.Consumer;

/** Keeps page rows in model order, separate from the add button and profile summary. */
final class SidebarView extends VBox {
    private final QuestBook book;
    private final Consumer<Page> show;
    private final VBox rows = new VBox();
    private final Map<Page, Button> buttons = new HashMap<>();
    private Page selected;

    SidebarView(QuestBook book, Consumer<Page> show) {
        this.book = book;
        this.show = show;
        getStyleClass().add("sidebar");
        Button add = new Button("+ Add Page");
        add.setMaxWidth(Double.MAX_VALUE);
        add.getStyleClass().addAll("page-btn", "clickable");
        add.visibleProperty().bind(book.editModeProperty());
        add.managedProperty().bind(add.visibleProperty());
        add.setOnAction(e -> book.addPage());
        Label xp = new Label();
        xp.textProperty().bind(book.getProfile().totalXPProperty().asString("%d XP"));
        ScrollPane scroll = new ScrollPane(rows);
        scroll.setFitToWidth(true);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        getChildren().addAll(scroll, add, xp);
        book.getPages().forEach(this::append);
        if (!buttons.isEmpty()) select(book.getPages().getFirst());
        book.getPages()
                .addListener(
                        (ListChangeListener<Page>)
                                change -> {
                                    while (change.next()) {
                                        for (Page removed : change.getRemoved()) {
                                            rows.getChildren().remove(change.getFrom());
                                            buttons.remove(removed);
                                            if (selected == removed)
                                                select(
                                                        book.getPages().isEmpty()
                                                                ? null
                                                                : book.getPages().getFirst());
                                        }
                                        for (Page page : change.getAddedSubList()) {
                                            append(page);
                                            select(page);
                                        }
                                    }
                                });
    }

    private void append(Page page) {
        Button button = new Button();
        button.textProperty().bind(page.nameProperty());
        button.setOnAction(e -> select(page));
        button.setMaxWidth(Double.MAX_VALUE);
        button.getStyleClass().addAll("page-btn", "clickable");
        HBox.setHgrow(button, Priority.ALWAYS);
        TextField name = new TextField();
        name.textProperty().bindBidirectional(page.nameProperty());
        name.setOnAction(e -> book.setEditMode(false));
        name.setOnMouseClicked(e -> select(page));
        HBox.setHgrow(name, Priority.ALWAYS);
        Button delete = new Button("", new FontIcon(Feather.TRASH_2));
        delete.setAccessibleText("Delete page");
        delete.getStyleClass().addAll("close-btn", "clickable");
        delete.setOnAction(
                e -> {
                    Alert confirm =
                            new Alert(
                                    Alert.AlertType.CONFIRMATION,
                                    "Delete " + page.getName() + " and all its quests?");
                    if (confirm.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK)
                        book.removePage(page);
                });
        button.visibleProperty().bind(book.editModeProperty().not());
        button.managedProperty().bind(button.visibleProperty());
        name.visibleProperty().bind(book.editModeProperty());
        name.managedProperty().bind(name.visibleProperty());
        delete.visibleProperty().bind(book.editModeProperty());
        delete.managedProperty().bind(delete.visibleProperty());
        rows.getChildren().add(new HBox(5, button, name, delete));
        buttons.put(page, button);
    }

    private void select(Page page) {
        if (buttons.containsKey(selected)) buttons.get(selected).getStyleClass().remove("selected");
        selected = page;
        if (page != null) buttons.get(page).getStyleClass().add("selected");
        show.accept(page);
    }
}
