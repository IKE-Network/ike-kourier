package network.ike.kourier.dashboard;

import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * What a node answers to {@code status}, and what {@code nodes} lists for each node of a machine.
 * A field the node left out reads as null, zero, false or empty, and a field the dashboard does
 * not know is passed over.
 *
 * @param machine          the node's own name for its machine, null when not said
 * @param node             the node's name on its machine, null when not said
 * @param version          the node's version, null when not said
 * @param home             the node's folder, null when not said
 * @param initialised      whether the node exists, with its folder, keys and settings
 * @param agentInstalled   whether the node's background service is installed
 * @param running          whether the node is running
 * @param pid              the running node's process id, null when not running
 * @param startedAt        when the running node started, null when not running
 * @param lastPassAt       when the node last passed over its kouriers, null when not running
 * @param lastPassFailures what failed in that pass, in the node's words
 * @param kouriers         how many kouriers the node holds
 * @param outstanding      how many of them are waiting for the curator or in dialog
 * @param atRest           how many of them are at rest
 * @param setAside         how many of them are set aside
 * @param deadLetters      how many dead letters the node holds
 * @param inFleet          whether the node has been given a fleet's configuration
 * @param stations         the stations the node runs
 */
public record NodeStatus(String machine, String node, String version, String home, boolean initialised,
                         boolean agentInstalled, boolean running, Long pid, Instant startedAt, Instant lastPassAt,
                         List<String> lastPassFailures, int kouriers, int outstanding, int atRest, int setAside,
                         int deadLetters, boolean inFleet, List<Station> stations) {

    /** The kind of station that takes mail in, as a node names it; only a node with one launches a test agent. */
    public static final String MAIL_ADAPTER_KIND = "Mail adapter station";

    /**
     * Keeps the lists unchangeable.
     *
     * @param machine          the node's own name for its machine
     * @param node             the node's name on its machine
     * @param version          the node's version
     * @param home             the node's folder
     * @param initialised      whether the node exists
     * @param agentInstalled   whether the node's background service is installed
     * @param running          whether the node is running
     * @param pid              the running node's process id
     * @param startedAt        when the running node started
     * @param lastPassAt       when the node last passed over its kouriers
     * @param lastPassFailures what failed in that pass
     * @param kouriers         how many kouriers the node holds
     * @param outstanding      how many are waiting for the curator or in dialog
     * @param atRest           how many are at rest
     * @param setAside         how many are set aside
     * @param deadLetters      how many dead letters the node holds
     * @param inFleet          whether the node has been given a fleet's configuration
     * @param stations         the stations the node runs
     */
    public NodeStatus {
        lastPassFailures = lastPassFailures == null ? List.of() : List.copyOf(lastPassFailures);
        stations = stations == null ? List.of() : List.copyOf(stations);
    }

    /**
     * Reads what {@code status} printed.
     *
     * @param json the JSON object the node printed
     * @return the status
     * @throws NodeException if the text is not a JSON object
     */
    public static NodeStatus parse(String json) throws NodeException {
        JsonNode root = Json.parse(json, "the node's status");
        if (!root.isObject()) {
            throw new NodeException(NodeException.Kind.UNREADABLE,
                    "Could not read the node's status: it is not a JSON object.");
        }
        return of(root);
    }

    /**
     * Reads what {@code nodes} printed.
     *
     * @param json the JSON array the node software printed
     * @return the status of each node, in the software's order; empty when the machine has none
     * @throws NodeException if the text is not a JSON array
     */
    public static List<NodeStatus> parseAll(String json) throws NodeException {
        JsonNode root = Json.parse(json, "the machine's list of nodes");
        if (!root.isArray()) {
            throw new NodeException(NodeException.Kind.UNREADABLE,
                    "Could not read the machine's list of nodes: it is not a JSON array.");
        }
        List<NodeStatus> nodes = new ArrayList<>();
        for (JsonNode one : root) {
            if (one.isObject()) {
                nodes.add(of(one));
            }
        }
        return List.copyOf(nodes);
    }

    private static NodeStatus of(JsonNode root) {
        List<Station> stations = new ArrayList<>();
        JsonNode listed = root.path("stations");
        if (listed.isArray()) {
            for (JsonNode station : listed) {
                if (station.isObject()) {
                    stations.add(new Station(Json.textOrEmpty(station, "station"), Json.textOrEmpty(station, "name"),
                            Json.textOrEmpty(station, "kind")));
                }
            }
        }
        return new NodeStatus(Json.text(root, "machine"), Json.text(root, "node"), Json.text(root, "version"),
                Json.text(root, "home"), Json.flag(root, "initialised"), Json.flag(root, "agentInstalled"),
                Json.flag(root, "running"), Json.longOrNull(root, "pid"), Json.instant(root, "startedAt"),
                Json.instant(root, "lastPassAt"), Json.texts(root, "lastPassFailures"), Json.number(root, "kouriers"),
                Json.number(root, "outstanding"), Json.number(root, "atRest"), Json.number(root, "setAside"),
                Json.number(root, "deadLetters"), Json.flag(root, "inFleet"), stations);
    }

    /**
     * The state of the node this status describes.
     *
     * @return running or stopped
     */
    public NodeState state() {
        return running ? NodeState.RUNNING : NodeState.STOPPED;
    }

    /**
     * Whether the node has a station that takes mail in, and so can launch a test agent.
     *
     * @return whether one of its stations is of the kind {@value #MAIL_ADAPTER_KIND}
     */
    public boolean takesMail() {
        return stations.stream().anyMatch(station -> MAIL_ADAPTER_KIND.equals(station.kind()));
    }

    /**
     * The roles the node plays, by the names of its stations.
     *
     * @return such as "Mail adapter, Scoring"; "no stations" for a node without any
     */
    public String roles() {
        List<String> names = new ArrayList<>();
        for (Station station : stations) {
            names.add(station.name().isEmpty() ? "Unnamed station" : station.name());
        }
        return names.isEmpty() ? "no stations" : String.join(", ", names);
    }
}
