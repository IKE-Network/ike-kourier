package network.ike.kourier.dashboard;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads what a station's command prints as JSON, by field, so a field the dashboard does not know is
 * passed over and one that is missing reads as nothing.
 */
final class Json {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private Json() {
    }

    /**
     * Parses text as JSON.
     *
     * @param text what a command printed
     * @param what what the text is, for the failure message
     * @return the JSON
     * @throws StationException if the text is not JSON
     */
    static JsonNode parse(String text, String what) throws StationException {
        if (text == null || text.isBlank()) {
            throw new StationException(StationException.Kind.UNREADABLE, "Could not read " + what + ": nothing was printed.");
        }
        try {
            return MAPPER.readTree(text);
        } catch (JacksonException e) {
            throw new StationException(StationException.Kind.UNREADABLE,
                    "Could not read " + what + ": it is not JSON (" + e.getOriginalMessage() + ").");
        }
    }

    /** A new, empty JSON object. */
    static ObjectNode object() {
        return MAPPER.createObjectNode();
    }

    /** A new, empty JSON array. */
    static ArrayNode array() {
        return MAPPER.createArrayNode();
    }

    /** JSON as text, on one line. */
    static String write(JsonNode json) {
        return MAPPER.writeValueAsString(json);
    }

    /** A field's text; null when the field is missing or null. */
    static String text(JsonNode object, String field) {
        JsonNode value = object.path(field);
        if (value.isMissingNode() || value.isNull()) {
            return null;
        }
        return value.isString() ? value.stringValue() : value.toString();
    }

    /** A field's text; empty when the field is missing or null. */
    static String textOrEmpty(JsonNode object, String field) {
        String text = text(object, field);
        return text == null ? "" : text;
    }

    /** A field's whole number; zero when the field is missing or is not a number. */
    static int number(JsonNode object, String field) {
        JsonNode value = object.path(field);
        return value.isNumber() ? value.asInt(0) : 0;
    }

    /** A field's whole number; null when the field is missing or is not a number. */
    static Long longOrNull(JsonNode object, String field) {
        JsonNode value = object.path(field);
        return value.isNumber() ? Long.valueOf(value.asLong(0)) : null;
    }

    /** A field's yes or no; no when the field is missing or is neither. */
    static boolean flag(JsonNode object, String field) {
        JsonNode value = object.path(field);
        return value.isBoolean() && value.asBoolean(false);
    }

    /** A field's instant; null when the field is missing, null, or not an ISO-8601 instant. */
    static Instant instant(JsonNode object, String field) {
        String text = text(object, field);
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** A field's array of texts; empty when the field is missing or is not an array. */
    static List<String> texts(JsonNode object, String field) {
        List<String> texts = new ArrayList<>();
        JsonNode array = object.path(field);
        if (array.isArray()) {
            for (JsonNode value : array) {
                if (!value.isNull()) {
                    texts.add(value.isString() ? value.stringValue() : value.toString());
                }
            }
        }
        return List.copyOf(texts);
    }
}
