package network.ike.kourier.dashboard;

import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * What a node answers to {@code status}. A field the node left out reads as null, zero, false or
 * empty, and a field the dashboard does not know is passed over.
 *
 * @param machine          the node's own name for its machine, null when not said
 * @param version          the node's version, null when not said
 * @param home             the node's folder, null when not said
 * @param initialised      whether the node has its folder, keys and settings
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
 * @param stations         the stations the node runs
 */
public record NodeStatus(String machine, String version, String home, boolean initialised, boolean agentInstalled,
                         boolean running, Long pid, Instant startedAt, Instant lastPassAt,
                         List<String> lastPassFailures, int kouriers, int outstanding, int atRest, int setAside,
                         int deadLetters, List<Station> stations) {

    /**
     * Keeps the lists unchangeable.
     *
     * @param machine          the node's own name for its machine
     * @param version          the node's version
     * @param home             the node's folder
     * @param initialised      whether the node has its folder, keys and settings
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
        return new NodeStatus(Json.text(root, "machine"), Json.text(root, "version"), Json.text(root, "home"),
                Json.flag(root, "initialised"), Json.flag(root, "agentInstalled"), Json.flag(root, "running"),
                Json.longOrNull(root, "pid"), Json.instant(root, "startedAt"), Json.instant(root, "lastPassAt"),
                Json.texts(root, "lastPassFailures"), Json.number(root, "kouriers"), Json.number(root, "outstanding"),
                Json.number(root, "atRest"), Json.number(root, "setAside"), Json.number(root, "deadLetters"), stations);
    }

    /**
     * The state of the node this status describes.
     *
     * @return not initialised, stopped or running
     */
    public NodeState state() {
        if (!initialised) {
            return NodeState.NOT_INITIALISED;
        }
        return running ? NodeState.RUNNING : NodeState.STOPPED;
    }
}
