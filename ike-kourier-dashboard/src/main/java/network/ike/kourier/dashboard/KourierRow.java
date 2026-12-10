package network.ike.kourier.dashboard;

import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * One kourier a station holds, as the station's {@code kouriers} command lists it. A field the station left
 * out reads as empty, zero or null.
 *
 * @param kourier     the kourier's UUID
 * @param subject     its subject, empty when not said
 * @param sender      who sent it, empty when not said
 * @param state       its state as the station wrote it, such as {@code WAITING_FOR_CURATOR}; empty when not said
 * @param disposition its disposition, such as "Reply needed"; null when it has none
 * @param commits     how many commits its chain has
 * @param hopBudget   how many commits its chain may have
 * @param rounds      how many rounds of dialog it has had
 * @param heads       how many heads its chain has
 * @param lastChange  when it last changed, null when not said
 */
public record KourierRow(String kourier, String subject, String sender, String state, String disposition,
                         int commits, int hopBudget, int rounds, int heads, Instant lastChange) {

    /**
     * Reads what {@code kouriers} printed.
     *
     * @param json the JSON array the station printed
     * @return the kouriers, in the station's order
     * @throws StationException if the text is not a JSON array
     */
    public static List<KourierRow> parseAll(String json) throws StationException {
        JsonNode root = Json.parse(json, "the station's list of kouriers");
        if (!root.isArray()) {
            throw new StationException(StationException.Kind.UNREADABLE,
                    "Could not read the station's list of kouriers: it is not a JSON array.");
        }
        List<KourierRow> rows = new ArrayList<>();
        for (JsonNode row : root) {
            if (row.isObject()) {
                rows.add(new KourierRow(Json.textOrEmpty(row, "kourier"), Json.textOrEmpty(row, "subject"),
                        Json.textOrEmpty(row, "sender"), Json.textOrEmpty(row, "state"), Json.text(row, "disposition"),
                        Json.number(row, "commits"), Json.number(row, "hopBudget"), Json.number(row, "rounds"),
                        Json.number(row, "heads"), Json.instant(row, "lastChange")));
            }
        }
        return List.copyOf(rows);
    }

    /**
     * The state in words: a known state's words, and an unknown one as its own text.
     *
     * @return the words
     */
    public String stateWords() {
        return KourierState.wordsFor(state);
    }

    /**
     * The commits against the hop budget, as a person reads them.
     *
     * @return such as "5 of 16"
     */
    public String commitsOfBudget() {
        return commits + " of " + hopBudget;
    }
}
