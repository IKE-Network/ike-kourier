package network.ike.kourier.dashboard;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * The words a person reads for a machine, its node and its kouriers; the window and the headless
 * command say the same.
 */
public final class MachineWords {

    private static final DateTimeFormatter LOCAL_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT);

    private MachineWords() {
    }

    /**
     * An instant in a time zone, to the second.
     *
     * @param instant the instant; may be null
     * @param zone    the zone to show it in
     * @return such as "2026-12-10 10:05:10", empty for null
     */
    public static String time(Instant instant, ZoneId zone) {
        return instant == null ? "" : LOCAL_TIME.format(instant.atZone(zone));
    }

    /**
     * The state of a machine's node in words, with the time of its last pass when it is running.
     *
     * @param reading what was read of the machine
     * @param zone    the zone to show the time in
     * @return such as "Running, last pass 2026-12-10 10:05:10"
     */
    public static String state(MachineReading reading, ZoneId zone) {
        String words = reading.state().words();
        NodeStatus status = reading.status();
        if (reading.state() == NodeState.RUNNING && status != null) {
            return words + (status.lastPassAt() == null
                    ? ", no pass yet"
                    : ", last pass " + time(status.lastPassAt(), zone));
        }
        return words;
    }

    /**
     * The counts of a node in words.
     *
     * @param status the node's status
     * @return such as "3 kouriers, 1 waiting for the curator or in dialog, 0 set aside, 0 dead letters"
     */
    public static String counts(NodeStatus status) {
        return status.kouriers() + (status.kouriers() == 1 ? " kourier, " : " kouriers, ")
                + status.outstanding() + " waiting for the curator or in dialog, "
                + status.setAside() + " set aside, "
                + status.deadLetters() + (status.deadLetters() == 1 ? " dead letter" : " dead letters");
    }

    /**
     * The node's version in words.
     *
     * @param status the node's status
     * @return such as "version 1-SNAPSHOT", empty when the node did not say
     */
    public static String version(NodeStatus status) {
        return status.version() == null || status.version().isBlank() ? "" : "version " + status.version();
    }

    /**
     * One line for a machine: its name, the state of its node, and the node's counts and version
     * when the node answered.
     *
     * @param reading what was read of the machine
     * @param zone    the zone to show times in
     * @return the line
     */
    public static String line(MachineReading reading, ZoneId zone) {
        StringBuilder line = new StringBuilder(reading.machine().shownName()).append(": ").append(state(reading, zone));
        NodeStatus status = reading.status();
        if (status != null) {
            line.append("; ").append(counts(status));
            String version = version(status);
            if (!version.isEmpty()) {
                line.append("; ").append(version);
            }
        }
        return line.toString();
    }

    /**
     * One line for a station.
     *
     * @param station the station
     * @return such as "Kernel (Kernel station) 0f3c…"
     */
    public static String station(Station station) {
        StringBuilder line = new StringBuilder(station.name().isEmpty() ? "Unnamed station" : station.name());
        if (!station.kind().isEmpty()) {
            line.append(" (").append(station.kind()).append(')');
        }
        if (!station.station().isEmpty()) {
            line.append("  ").append(station.station());
        }
        return line.toString();
    }
}
