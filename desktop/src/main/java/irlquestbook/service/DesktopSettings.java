package irlquestbook.service;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Device preferences are independent of both local books and authenticated profiles. */
public final class DesktopSettings {
    public enum Option {
        LEGEND(true),
        QUEST_NAMES(true),
        WHEEL_ZOOM(true),
        REVERSE_ZOOM(false),
        EDIT_ONLY_DRAG(false),
        CONFIRM_FORMAT(false);

        final boolean initial;

        Option(boolean initial) {
            this.initial = initial;
        }
    }

    private final Path file;
    private Set<Option> enabled = defaults();

    /** Demos and isolated views keep changes in memory. */
    public DesktopSettings() {
        file = null;
    }

    public DesktopSettings(Path file) throws IOException {
        this.file = file;
        Properties properties = new Properties();
        try (var input = Files.newInputStream(file)) {
            properties.load(input);
        } catch (NoSuchFileException missing) {
            return;
        } catch (IllegalArgumentException broken) {
            throw new IOException("Invalid settings file", broken);
        }
        var loaded = EnumSet.noneOf(Option.class);
        for (Option option : Option.values()) {
            String value = properties.getProperty(option.name());
            if ("true".equals(value) || (!"false".equals(value) && option.initial))
                loaded.add(option);
        }
        enabled = Set.copyOf(loaded);
    }

    public static Set<Option> defaults() {
        var options = EnumSet.noneOf(Option.class);
        for (Option option : Option.values()) if (option.initial) options.add(option);
        return Set.copyOf(options);
    }

    public Set<Option> enabled() {
        return enabled;
    }

    /** Publish the new snapshot only after the replacement file is in place. */
    public void save(Set<Option> options) throws IOException {
        var next = Set.copyOf(options);
        if (file != null) {
            Properties properties = new Properties();
            for (Option option : Option.values())
                properties.setProperty(option.name(), Boolean.toString(next.contains(option)));
            Path folder = Files.createDirectories(file.toAbsolutePath().getParent());
            Path temp = Files.createTempFile(folder, "settings-", ".tmp");
            try {
                try (var out = Files.newOutputStream(temp)) {
                    properties.store(out, "QuestBook desktop settings");
                }
                try {
                    Files.move(
                            temp,
                            file,
                            StandardCopyOption.ATOMIC_MOVE,
                            StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException unsupported) {
                    Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(temp);
            }
        }
        enabled = next;
    }
}
