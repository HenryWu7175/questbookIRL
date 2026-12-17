package irlquestbook.service;

import com.google.gson.*;
import com.google.gson.stream.JsonReader;

import irlquestbook.model.*;
import irlquestbook.service.BookData.*;
import irlquestbook.shared.Limits;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

/** Detached page or clipboard snapshot. The original objects and account never enter the copy. */
public final class PageTemplate {
    private final PageData data;

    private PageTemplate(PageData data) {
        this.data = data;
    }

    public String name() {
        return data.name();
    }

    /** Retain only edges whose endpoints are both being copied. */
    public static PageTemplate copy(String name, List<Quest> quests) {
        Set<UUID> selected = new HashSet<>();
        quests.forEach(q -> selected.add(q.getId()));
        List<NodeData> nodes =
                quests.stream()
                        .map(BookData::captureQuest)
                        .map(
                                q ->
                                        new NodeData(
                                                q.id(),
                                                q.name(),
                                                q.description(),
                                                q.x(),
                                                q.y(),
                                                false,
                                                q.prerequisites().stream()
                                                        .filter(selected::contains)
                                                        .toList(),
                                                q.tasks().stream()
                                                        .map(
                                                                t ->
                                                                        new TaskData(
                                                                                null, t.name(),
                                                                                false))
                                                        .toList(),
                                                q.rewards().stream()
                                                        .map(
                                                                r ->
                                                                        new RewardData(
                                                                                null, r.name(),
                                                                                false, r.xp()))
                                                        .toList()))
                        .toList();
        return new PageTemplate(new PageData(null, name, nodes));
    }

    /** Accept a standalone page or a saved book without running startup migrations. */
    public static List<PageTemplate> read(Path file) throws IOException {
        Gson gson = new Gson();
        try (JsonReader reader = TemplateInput.open(file)) {
            JsonObject root = gson.getAdapter(JsonElement.class).read(reader).getAsJsonObject();
            List<PageData> pages;
            boolean legacy = true;
            if (root.has("pages")) {
                BookData book = gson.fromJson(root, BookData.class);
                if (book.version() < 1 || book.version() > BookData.VERSION)
                    throw new IOException("Unsupported quest book version.");
                legacy = book.version() < BookData.VERSION;
                pages = book.pages();
            } else {
                pages = List.of(gson.fromJson(root, PageData.class));
            }
            if (pages.isEmpty()) throw new IOException("The book has no pages.");
            List<PageTemplate> result = new ArrayList<>();
            Set<UUID> ids = new HashSet<>();
            for (PageData source : pages) {
                String violation = questLimitViolation(source);
                if (violation != null) throw new IOException(violation);
                Page checked = new Page();
                checked.setName(source.name());
                if (!legacy && !ids.add(Objects.requireNonNull(source.id())))
                    throw new IOException("Duplicate page ID.");
                BookData.restoreNodes(checked, source.quests(), ids, legacy);
                result.add(copy(checked.getName(), checked.getQuests()));
            }
            return result;
        } catch (RuntimeException invalid) {
            throw new IOException(
                    "Invalid page data. Check quest IDs, tasks and connections.", invalid);
        }
    }

    public void write(Path file) throws IOException {
        new JsonPersistence(file).writeJson(data);
    }

    /** Check all nodes before publishing any, including copies from older local saves. */
    private static String questLimitViolation(PageData source) {
        for (NodeData node : source.quests()) {
            if (node.prerequisites().size() > Limits.MAX_PREREQUISITES)
                return "A quest can have up to " + Limits.MAX_PREREQUISITES + " prerequisites.";
            if (node.tasks().size() > Limits.MAX_SUBTASKS)
                return "A quest can have up to " + Limits.MAX_SUBTASKS + " subtasks.";
            if (node.rewards().size() > Limits.MAX_REWARDS)
                return "A quest can have up to " + Limits.MAX_REWARDS + " rewards.";
            if (node.rewards().stream().anyMatch(r -> r.xp() < 0 || r.xp() > Limits.MAX_REWARD_XP))
                return "Each reward can grant up to " + Limits.MAX_REWARD_XP + " XP.";
            if (tooLong(node.description(), Limits.MAX_DESCRIPTION))
                return "Descriptions can have up to " + Limits.MAX_DESCRIPTION + " characters.";
            if (tooLong(node.name(), Limits.MAX_NAME)
                    || node.tasks().stream().anyMatch(t -> tooLong(t.name(), Limits.MAX_NAME))
                    || node.rewards().stream().anyMatch(r -> tooLong(r.name(), Limits.MAX_NAME)))
                return "Names can have up to " + Limits.MAX_NAME + " characters.";
        }
        return null;
    }

    private static boolean tooLong(String text, int limit) {
        return text.codePointCount(0, text.length()) > limit;
    }

    public Page createPage() {
        Page page = new Page();
        page.setName(name());
        paste(page, 0, 0);
        return page;
    }

    /** Map old IDs to new IDs on each paste, preserving relative positions and shared edges. */
    public void paste(Page page, double offsetX, double offsetY) {
        if (!page.canAdd(data.quests().size()))
            throw new IllegalArgumentException("Too many quests for this page.");
        String violation = questLimitViolation(data);
        if (violation != null) throw new IllegalArgumentException(violation);
        Map<UUID, UUID> ids = new HashMap<>();
        data.quests().forEach(q -> ids.put(q.id(), UUID.randomUUID()));
        List<NodeData> nodes =
                data.quests().stream()
                        .map(
                                q ->
                                        new NodeData(
                                                ids.get(q.id()),
                                                q.name(),
                                                q.description(),
                                                q.x() + offsetX,
                                                q.y() + offsetY,
                                                q.manual(),
                                                q.prerequisites().stream().map(ids::get).toList(),
                                                q.tasks(),
                                                q.rewards()))
                        .toList();
        BookData.restoreNodes(page, nodes, new HashSet<>(), true);
    }
}
