package irlquestbook.backend;

import static irlquestbook.backend.ApiErrors.*;

import irlquestbook.shared.Limits;

/** Apply shared limits before SQL, counting code points like the desktop editor. */
final class PageValidation {
    private PageValidation() {}

    static String text(String value, int max) {
        if (value == null || value.indexOf(0) >= 0 || value.codePointCount(0, value.length()) > max)
            throw invalid(
                    "Text must contain at most " + max + " characters and no null characters.");
        return value;
    }

    static String name(String value) {
        if (text(value, Limits.MAX_NAME).isBlank()) throw invalid("Enter a name.");
        return value.strip();
    }

    static double coordinate(Double value) {
        if (value == null || !Double.isFinite(value))
            throw invalid("Coordinates must be finite numbers.");
        return value;
    }

    static void revision(Long expected, long actual) {
        if (expected == null || expected < 0)
            throw invalid("A nonnegative expectedVersion is required.");
        if (expected != actual) throw stale();
    }
}
