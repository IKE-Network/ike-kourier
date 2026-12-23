package network.ike.kourier.curator.view;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * What a curator station's command gives of its waiting kouriers.
 *
 * @param station      the station's name
 * @param curator      the curator service's UUID
 * @param dispositions the dispositions a person may choose, in the order they are offered
 * @param waiting      the waiting kouriers, the most recently received first
 */
public record Desk(String station, String curator, List<Disposition> dispositions, List<Waiting> waiting) {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /**
     * A disposition a person may choose.
     *
     * @param key        the word the station's command is given
     * @param name       its name
     * @param definition what it means
     */
    public record Disposition(String key, String name, String definition) {
    }

    /**
     * A recommendation that stands on a waiting kourier.
     *
     * @param recommendation  the Recommendation semantic's UUID
     * @param serviceName     the name of the service that made it
     * @param byCurator       whether the curator made it
     * @param disposition     the disposition's key
     * @param dispositionName the disposition's name
     * @param probability     its calibrated probability, when it was scored
     * @param grounds         the grounds the service gave, empty when none
     */
    public record Suggestion(String recommendation, String serviceName, boolean byCurator, String disposition,
                             String dispositionName, OptionalDouble probability, String grounds) {
    }

    /**
     * A kourier that waits for the curator.
     *
     * @param kourier     its UUID
     * @param subject     the message's subject line
     * @param sender      the message's sender
     * @param received    when the message was received
     * @param text        the message's text, with its headers, as the services read it
     * @param truncated   whether the text was cut short
     * @param message     the message as the station read it for a person; empty from a station whose
     *                    software is older than that
     * @param round       the round that surfaced it
     * @param commits     its number of commits
     * @param suggestions the recommendations that stand, most preferred first
     */
    public record Waiting(String kourier, String subject, String sender, Instant received, String text,
                          boolean truncated, Optional<Message> message, long round, int commits,
                          List<Suggestion> suggestions) {
    }

    /**
     * Copies the lists.
     *
     * @param station      the station
     * @param curator      the curator
     * @param dispositions the dispositions
     * @param waiting      the waiting kouriers
     */
    public Desk {
        dispositions = List.copyOf(dispositions);
        waiting = List.copyOf(waiting);
    }

    /**
     * Reads the JSON the {@code curator-waiting} command writes.
     *
     * @param json the JSON text
     * @return the desk
     * @throws CuratorException if it is not that JSON
     */
    public static Desk parse(String json) throws CuratorException {
        try {
            JsonNode root = JSON.readTree(json);
            List<Disposition> dispositions = new ArrayList<>();
            for (JsonNode one : root.required("dispositions")) {
                dispositions.add(new Disposition(text(one, "key"), text(one, "name"), one.path("definition").asString("")));
            }
            List<Waiting> waiting = new ArrayList<>();
            for (JsonNode one : root.required("waiting")) {
                List<Suggestion> suggestions = new ArrayList<>();
                for (JsonNode s : one.required("suggestions")) {
                    JsonNode probability = s.path("probability");
                    suggestions.add(new Suggestion(text(s, "recommendation"), text(s, "serviceName"),
                            s.path("byCurator").asBoolean(false), text(s, "disposition"), text(s, "dispositionName"),
                            probability.isNumber() ? OptionalDouble.of(probability.asDouble())
                                    : OptionalDouble.empty(), s.path("grounds").asString("")));
                }
                waiting.add(new Waiting(text(one, "kourier"), text(one, "subject"), text(one, "sender"),
                        Instant.parse(text(one, "received")), text(one, "text"), one.path("truncated").asBoolean(false),
                        one.path("message").isObject() ? Optional.of(Message.parse(one.path("message")))
                                : Optional.empty(),
                        one.path("round").asLong(0), one.path("commits").asInt(0), suggestions));
            }
            return new Desk(text(root, "station"), text(root, "curator"), dispositions, waiting);
        } catch (RuntimeException e) {
            throw new CuratorException("The station's answer could not be read: " + e.getMessage());
        }
    }

    private static String text(JsonNode node, String name) {
        return node.required(name).asString();
    }
}
