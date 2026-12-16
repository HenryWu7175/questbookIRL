package irlquestbook.service;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import irlquestbook.model.Page;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Check an immutable, byte-bounded input before Gson builds a tree or JavaFX creates any nodes. */
final class TemplateInput {
    static final int MAX_BYTES = 5_000_000;
    static final int MAX_DEPTH = 32;
    static final int MAX_PAGES = 100;
    static final int MAX_TOTAL_QUESTS = 5000;
    private int quests;
    private int values;

    private TemplateInput() {}

    static JsonReader open(Path path) throws IOException {
        if (!Files.isRegularFile(path)) throw new IOException("Choose a regular JSON file.");
        byte[] bytes;
        try (InputStream input = Files.newInputStream(path)) {
            // Bound the read itself, including files that grow after selection.
            bytes = input.readNBytes(MAX_BYTES + 1);
        }
        if (bytes.length > MAX_BYTES) throw new IOException("The import limit is 5 MB.");
        String json = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        try (JsonReader reader = new JsonReader(new StringReader(json))) {
            new TemplateInput().check(reader, "", 0);
            if (reader.peek() != JsonToken.END_DOCUMENT)
                throw new IOException("Expected one JSON document.");
        }
        return new JsonReader(new StringReader(json));
    }

    /** Count containers even inside unknown fields. Stop before descending beyond the limit. */
    private void check(JsonReader reader, String field, int depth) throws IOException {
        if (++values > 250000) throw new IOException("Too many JSON values in this file.");
        JsonToken token = reader.peek();
        if (depth >= MAX_DEPTH
                && (token == JsonToken.BEGIN_ARRAY || token == JsonToken.BEGIN_OBJECT))
            throw new IOException("JSON nesting exceeds " + MAX_DEPTH + " levels.");
        switch (token) {
            case BEGIN_OBJECT -> {
                reader.beginObject();
                Set<String> names = new HashSet<>();
                while (reader.hasNext()) {
                    String key = reader.nextName();
                    if (key.length() > 128 || !names.add(key))
                        throw new IOException("Invalid or duplicate JSON field name.");
                    check(reader, key, depth + 1);
                }
                reader.endObject();
            }
            case BEGIN_ARRAY -> {
                reader.beginArray();
                int count = 0;
                while (reader.hasNext()) {
                    count++;
                    if (field.equals("pages") && count > MAX_PAGES)
                        throw new IOException(
                                "A book can have up to " + MAX_PAGES + " pages per import.");
                    if (field.equals("quests")) {
                        if (count > Page.MAX_QUESTS)
                            throw new IOException(
                                    "Each page can have up to " + Page.MAX_QUESTS + " quests.");
                        if (++quests > MAX_TOTAL_QUESTS)
                            throw new IOException(
                                    "A book can contain up to "
                                            + MAX_TOTAL_QUESTS
                                            + " quests per import.");
                    }
                    check(reader, "", depth + 1);
                }
                reader.endArray();
            }
            case STRING, NUMBER -> {
                String value = reader.nextString();
                int max = field.equals("description") ? Page.MAX_DESCRIPTION : Page.MAX_NAME;
                if (value.codePointCount(0, value.length()) > max)
                    throw new IOException("Text exceeds the " + max + " character limit.");
            }
            case NULL, BOOLEAN -> reader.skipValue();
            default -> throw new IOException("Expected a JSON value.");
        }
    }
}
