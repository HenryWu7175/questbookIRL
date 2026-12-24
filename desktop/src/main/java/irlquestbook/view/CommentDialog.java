package irlquestbook.view;

import static irlquestbook.shared.Discussion.*;

import irlquestbook.service.CloudPages;
import irlquestbook.shared.CloudPage;

import javafx.animation.*;
import javafx.geometry.*;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.Window;
import javafx.util.Duration;

import java.time.*;
import java.time.format.*;
import java.util.*;

/** Paginated page timeline or a single quest discussion. Refreshes never replace the composer. */
final class CommentDialog extends Dialog<Void> {
    private static final DateTimeFormatter TIME =
            DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
                    .withZone(ZoneId.systemDefault());
    private final CloudPages pages;
    private final UUID page, quest;
    private final String link;
    private final Map<UUID, String> titles = new HashMap<>();
    private final VBox cards = new VBox(9);
    private final ScrollPane scroll = new ScrollPane(cards);
    private final Button older = new Button("Older"),
            newer = new Button("Newer"),
            read = new Button("Mark shown as read"),
            post = new Button("Post");
    private final Label message = new Label(), counter = new Label();
    private final TextArea draft = new TextArea();
    private final VBox composer = new VBox(6);
    private final Deque<Long> cursors = new ArrayDeque<>();
    private final Timeline timer = new Timeline(new KeyFrame(Duration.seconds(6), e -> refresh()));
    private Batch batch;
    private Post pending;
    private boolean busy;

    CommentDialog(
            Window owner,
            CloudPages pages,
            CloudPage.Snapshot saved,
            CloudPage.Node target,
            String link) {
        initOwner(owner);
        this.pages = pages;
        page = saved.page().id();
        quest = target == null ? null : target.id();
        this.link = link;
        for (var node : saved.page().quests()) titles.put(node.id(), node.name());
        setTitle(target == null ? "Page comments" : "Quest comments");
        var pane = getDialogPane();
        pane.getStylesheets().add(getClass().getResource("/style.css").toExternalForm());
        pane.getStyleClass().add("page");
        pane.getButtonTypes().add(ButtonType.CLOSE);
        var title = label(target == null ? saved.page().name() : target.name(), "profile-value");
        var navigation = new HBox(8, newer, older, read);
        message.setWrapText(true);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.setPrefViewportHeight(320);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        draft.setWrapText(true);
        draft.setPrefRowCount(3);
        draft.setPromptText(target == null ? "Comment on this page" : "Comment on this quest");
        draft.setAccessibleText(draft.getPromptText());
        draft.textProperty().addListener((obs, old, value) -> updateControls());
        var actions = new HBox(10, counter, post);
        actions.setAlignment(Pos.CENTER_RIGHT);
        post.getStyleClass().addAll("profile-action", "profile-primary");
        composer.getChildren().addAll(draft, actions);
        composer.managedProperty().bind(composer.visibleProperty());
        var body = new VBox(10, title, navigation, scroll, message, composer);
        body.setPrefWidth(515);
        body.setPadding(new Insets(12));
        pane.setContent(body);
        setResizable(true);
        cursors.push(Long.MAX_VALUE);
        newer.setOnAction(
                e -> {
                    cursors.pop();
                    refresh();
                });
        older.setOnAction(
                e -> {
                    cursors.push(batch.items().getLast().ordinal());
                    refresh();
                });
        read.setOnAction(
                e -> {
                    var ids =
                            batch.items().stream()
                                    .filter(Comment::unread)
                                    .map(Comment::id)
                                    .toList();
                    startMutation();
                    pages.markRead(page, new Seen(ids), link, this::changed, this::failed);
                });
        post.setOnAction(e -> send());
        timer.setCycleCount(Animation.INDEFINITE);
        setOnShown(
                e -> {
                    refresh();
                    timer.play();
                });
        setOnHidden(e -> timer.stop());
        updateControls();
    }

    private static Label label(String text, String style) {
        var value = new Label(text);
        value.setMnemonicParsing(false);
        value.setWrapText(true);
        value.getStyleClass().add(style);
        value.setMaxWidth(Double.MAX_VALUE);
        value.setMinWidth(0);
        return value;
    }

    private void updateControls() {
        int size = draft.getText().codePointCount(0, draft.getLength());
        counter.setText(size + " / " + MAX_LENGTH);
        post.setDisable(busy || size > MAX_LENGTH || draft.getText().isBlank());
        composer.setVisible(batch != null && batch.canPost());
        read.setDisable(busy || batch == null || batch.items().stream().noneMatch(Comment::unread));
        older.setDisable(busy || batch == null || !batch.more());
        newer.setDisable(busy || cursors.size() < 2);
        cards.setDisable(busy);
    }

    private void refresh() {
        if (busy || !isShowing()) return;
        busy = true;
        updateControls();
        pages.comments(
                page,
                quest,
                cursors.peek(),
                link,
                result -> {
                    if (!isShowing()) return;
                    busy = false;
                    if (!result.equals(batch)) display(result);
                    message.setText(
                            result.canPost()
                                    ? (quest == null ? "Open a quest to comment on it." : "")
                                    : "Read only");
                    updateControls();
                },
                this::failed);
    }

    /** Render user content as plain text. The server decides which delete controls to show. */
    void display(Batch result) {
        batch = result;
        cards.getChildren().clear();
        if (result.items().isEmpty())
            cards.getChildren().add(label("No comments yet.", "profile-muted"));
        for (var item : result.items()) {
            var who = label(item.mine() ? "You" : item.author(), "profile-label");
            HBox.setHgrow(who, Priority.ALWAYS);
            var header =
                    new HBox(
                            8,
                            who,
                            label(TIME.format(Instant.parse(item.createdAt())), "profile-muted"));
            header.setAlignment(Pos.CENTER_LEFT);
            if (item.unread()) header.getChildren().add(label("New", "comment-badge"));
            if (item.canDelete()) {
                Button remove = new Button("Delete");
                remove.setOnAction(e -> remove(item));
                header.getChildren().add(remove);
            }
            var card = new VBox(6, header);
            card.getStyleClass().add("profile-card");
            if (quest == null)
                card.getChildren()
                        .add(
                                label(
                                        item.questId() == null
                                                ? "Page"
                                                : titles.getOrDefault(
                                                        item.questId(), "Removed quest"),
                                        "profile-muted"));
            card.getChildren().add(label(item.text(), "comment-body"));
            cards.getChildren().add(card);
        }
        updateControls();
    }

    private void startMutation() {
        busy = true;
        draft.setEditable(false);
        updateControls();
    }

    private void send() {
        var text = draft.getText();
        if (pending == null || !pending.text().equals(text))
            pending = new Post(UUID.randomUUID(), quest, text);
        startMutation();
        pages.postComment(
                page,
                pending,
                link,
                () -> {
                    pending = null;
                    draft.clear();
                    cursors.clear();
                    cursors.push(Long.MAX_VALUE);
                    scroll.setVvalue(0);
                    changed();
                },
                this::failed);
    }

    private void remove(Comment item) {
        startMutation();
        var confirm =
                new Alert(
                        Alert.AlertType.CONFIRMATION,
                        "Delete this comment for everyone?",
                        ButtonType.CANCEL,
                        ButtonType.OK);
        confirm.initOwner(getDialogPane().getScene().getWindow());
        if (confirm.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK)
            pages.deleteComment(page, item.id(), link, this::changed, this::failed);
        else changed();
    }

    private void changed() {
        busy = false;
        draft.setEditable(true);
        refresh();
    }

    private void failed(String error) {
        busy = false;
        draft.setEditable(true);
        if (error.startsWith("Page unavailable") || error.startsWith("Session expired")) {
            cards.getChildren().clear();
            batch = null;
            timer.stop();
        }
        message.setText(error);
        updateControls();
    }
}
