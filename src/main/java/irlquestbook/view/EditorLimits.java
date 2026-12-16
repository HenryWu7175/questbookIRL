package irlquestbook.view;

import irlquestbook.model.Page;

import javafx.scene.control.*;

/** Reject oversized edits as a unit, allowing existing long values to be shortened. */
final class EditorLimits {
    private EditorLimits() {}

    static void name(TextField field) {
        limit(field, Page.MAX_NAME);
    }

    static void description(TextArea field) {
        limit(field, Page.MAX_DESCRIPTION);
    }

    private static void limit(TextInputControl field, int max) {
        Tooltip hint = new Tooltip("Maximum " + max + " characters");
        hint.getStyleClass().add("quest-tooltip");
        field.setTooltip(hint);
        field.setTextFormatter(
                new TextFormatter<>(
                        change -> {
                            if (!change.isContentChange()) return change;
                            String text = change.getControlNewText();
                            int length = text.codePointCount(0, text.length());
                            if (length <= max) return change;
                            String before = change.getControlText();
                            return length < before.codePointCount(0, before.length())
                                    ? change
                                    : null;
                        }));
    }
}
