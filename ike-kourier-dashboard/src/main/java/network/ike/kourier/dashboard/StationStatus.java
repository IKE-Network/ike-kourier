package network.ike.kourier.dashboard;

import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * What a station answers to {@code status}, and what {@code stations} lists for each station of a machine.
 * A field the station left out reads as null, zero, false or empty, and a field the dashboard does
 * not know is passed over.
 *
 * @param machine          the station's own name for its machine, null when not said
 * @param station             the station's name on its machine, null when not said
 * @param version          the station's version, null when not said
 * @param home             the station's folder, null when not said
 * @param initialised      whether the station exists, with its folder, keys and settings
 * @param agentInstalled   whether the station starts at login
 * @param running          whether the station is running
 * @param pid              the running station's process id, null when not running
 * @param startedAt        when the running station started, null when not running
 * @param lastPassAt       when the station last passed over its kouriers, null when not running
 * @param lastPassFailures what failed in that pass, in the station's words
 * @param kouriers         how many kouriers the station holds
 * @param outstanding      how many of them are waiting for the curator or in dialog
 * @param atRest           how many of them are at rest
 * @param setAside         how many of them are set aside
 * @param deadLetters      how many dead letters the station holds
 * @param inFleet          whether the station has been given a fleet's configuration
 * @param services         the services the station runs
 */
public record StationStatus(String machine, String station, String version, String home, boolean initialised,
                         boolean agentInstalled, boolean running, Long pid, Instant startedAt, Instant lastPassAt,
                         List<String> lastPassFailures, int kouriers, int outstanding, int atRest, int setAside,
                         int deadLetters, boolean inFleet, List<Service> services) {

    /** The kind of service that takes mail in, as a station names it; only a station with one launches a test agent. */
    public static final String MAIL_ADAPTER_KIND = "Mail adapter service";

    /**
     * Keeps the lists unchangeable.
     *
     * @param machine          the station's own name for its machine
     * @param station             the station's name on its machine
     * @param version          the station's version
     * @param home             the station's folder
     * @param initialised      whether the station exists
     * @param agentInstalled   whether the station starts at login
     * @param running          whether the station is running
     * @param pid              the running station's process id
     * @param startedAt        when the running station started
     * @param lastPassAt       when the station last passed over its kouriers
     * @param lastPassFailures what failed in that pass
     * @param kouriers         how many kouriers the station holds
     * @param outstanding      how many are waiting for the curator or in dialog
     * @param atRest           how many are at rest
     * @param setAside         how many are set aside
     * @param deadLetters      how many dead letters the station holds
     * @param inFleet          whether the station has been given a fleet's configuration
     * @param services         the services the station runs
     */
    public StationStatus {
        lastPassFailures = lastPassFailures == null ? List.of() : List.copyOf(lastPassFailures);
        services = services == null ? List.of() : List.copyOf(services);
    }

    /**
     * Reads what {@code status} printed.
     *
     * @param json the JSON object the station printed
     * @return the status
     * @throws StationException if the text is not a JSON object
     */
    public static StationStatus parse(String json) throws StationException {
        JsonNode root = Json.parse(json, "the station's status");
        if (!root.isObject()) {
            throw new StationException(StationException.Kind.UNREADABLE,
                    "Could not read the station's status: it is not a JSON object.");
        }
        return of(root);
    }

    /**
     * Reads what {@code stations} printed.
     *
     * @param json the JSON array the station software printed
     * @return the status of each station, in the software's order; empty when the machine has none
     * @throws StationException if the text is not a JSON array
     */
    public static List<StationStatus> parseAll(String json) throws StationException {
        JsonNode root = Json.parse(json, "the machine's list of stations");
        if (!root.isArray()) {
            throw new StationException(StationException.Kind.UNREADABLE,
                    "Could not read the machine's list of stations: it is not a JSON array.");
        }
        List<StationStatus> stations = new ArrayList<>();
        for (JsonNode one : root) {
            if (one.isObject()) {
                stations.add(of(one));
            }
        }
        return List.copyOf(stations);
    }

    private static StationStatus of(JsonNode root) {
        List<Service> services = new ArrayList<>();
        JsonNode listed = root.path("services");
        if (listed.isArray()) {
            for (JsonNode service : listed) {
                if (service.isObject()) {
                    services.add(new Service(Json.textOrEmpty(service, "service"), Json.textOrEmpty(service, "name"),
                            Json.textOrEmpty(service, "kind")));
                }
            }
        }
        return new StationStatus(Json.text(root, "machine"), Json.text(root, "station"), Json.text(root, "version"),
                Json.text(root, "home"), Json.flag(root, "initialised"), Json.flag(root, "agentInstalled"),
                Json.flag(root, "running"), Json.longOrNull(root, "pid"), Json.instant(root, "startedAt"),
                Json.instant(root, "lastPassAt"), Json.texts(root, "lastPassFailures"), Json.number(root, "kouriers"),
                Json.number(root, "outstanding"), Json.number(root, "atRest"), Json.number(root, "setAside"),
                Json.number(root, "deadLetters"), Json.flag(root, "inFleet"), services);
    }

    /**
     * The state of the station this status describes.
     *
     * @return running or stopped
     */
    public StationState state() {
        return running ? StationState.RUNNING : StationState.STOPPED;
    }

    /**
     * Whether the station has a service that takes mail in, and so can launch a test agent.
     *
     * @return whether one of its services is of the kind {@value #MAIL_ADAPTER_KIND}
     */
    public boolean takesMail() {
        return services.stream().anyMatch(service -> MAIL_ADAPTER_KIND.equals(service.kind()));
    }

    /**
     * The roles the station plays, by the names of its services.
     *
     * @return such as "Mail adapter, Scoring"; "no services" for a station without any
     */
    public String roles() {
        List<String> names = new ArrayList<>();
        for (Service service : services) {
            names.add(service.name().isEmpty() ? "Unnamed service" : service.name());
        }
        return names.isEmpty() ? "no services" : String.join(", ", names);
    }
}
