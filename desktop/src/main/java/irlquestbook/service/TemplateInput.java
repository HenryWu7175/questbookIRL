package irlquestbook.service;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import irlquestbook.shared.Limits;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Check an immutable, byte-bounded input before Gson builds a tree or JavaFX creates any nodes. */
final class TemplateInput {
    private int quests;
    private int values;

    private TemplateInput() {}

    static JsonReader open(Path path) throws IOException {
        if (!Files.isRegularFile(path)) throw new IOException("Choose a regular JSON file.");
        byte[] bytes;
        try (InputStream input = Files.newInputStream(path)) {
            // Bound the read itself, including files that grow after selection.
            bytes = input.readNBytes(Limits.MAX_BYTES + 1);
        }
        if (bytes.length > Limits.MAX_BYTES) throw new IOException("The import limit is 5 MB.");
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
        if (++values > Limits.MAX_JSON_VALUES)
            throw new IOException("Too many JSON values in this file.");
        JsonToken token = reader.peek();
        if (depth >= Limits.MAX_DEPTH
                && (token == JsonToken.BEGIN_ARRAY || token == JsonToken.BEGIN_OBJECT))
            throw new IOException("JSON nesting exceeds " + Limits.MAX_DEPTH + " levels.");
        switch (token) {
            case BEGIN_OBJECT -> {
                reader.beginObject();
                Set<String> names = new HashSet<>();
                while (reader.hasNext()) {
                    String key = reader.nextName();
                    if (key.length() > Limits.MAX_FIELD_LENGTH || !names.add(key))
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
                    if (field.equals("pages") && count > Limits.MAX_PAGES)
                        throw new IOException(
                                "A book can have up to " + Limits.MAX_PAGES + " pages per import.");
                    if (field.equals("quests")) {
                        if (count > Limits.MAX_QUESTS)
                            throw new IOException(
                                    "Each page can have up to " + Limits.MAX_QUESTS + " quests.");
                        if (++quests > Limits.MAX_TOTAL_QUESTS)
                            throw new IOException(
                                    "A book can contain up to "
                                            + Limits.MAX_TOTAL_QUESTS
                                            + " quests per import.");
                    }
                    check(reader, "", depth + 1);
                }
                reader.endArray();
            }
            case STRING, NUMBER -> {
                String value = reader.nextString();
                int max = field.equals("description") ? Limits.MAX_DESCRIPTION : Limits.MAX_NAME;
                if (value.codePointCount(0, value.length()) > max)
                    throw new IOException("Text exceeds the " + max + " character limit.");
            }
            case NULL, BOOLEAN -> reader.skipValue();
            default -> throw new IOException("Expected a JSON value.");
        }
    }
}
