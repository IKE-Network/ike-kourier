package network.ike.kourier.dashboard;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * The words a person reads for a machine, its nodes and their kouriers; the window and the
 * headless command say the same.
 */
public final class MachineWords {

    /** What is said of a node that is not in the fleet. */
    public static final String NOT_IN_FLEET = "not in the fleet";

    /** What is said of a node that is in the fleet. */
    public static final String IN_FLEET = "in the fleet";

    /** What is said of a machine that has the node software and no node. */
    public static final String NO_NODES = "No nodes";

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
     * The state of a machine in words: the version of its node software where that is known, and
     * otherwise the state's own words.
     *
     * @param reading what was read of the machine
     * @return such as "version 1-SNAPSHOT", "Installed", "Unreachable" or "Not installed"
     */
    public static String machineState(MachineReading reading) {
        if (reading.state() == MachineState.INSTALLED && !reading.version().isEmpty()) {
            return version(reading.version());
        }
        return reading.state().words();
    }

    /**
     * The state of a node in words, with the time of its last pass when it is running.
     *
     * @param status  the node's status
     * @param machine the state of the node's machine; a node of a machine that no longer answers is
     *                not answering, whatever it last said
     * @param zone    the zone to show the time in
     * @return such as "Running, last pass 2026-12-10 10:05:10"
     */
    public static String nodeState(NodeStatus status, MachineState machine, ZoneId zone) {
        if (machine != MachineState.INSTALLED) {
            return NodeState.FAILED.words();
        }
        if (status.running()) {
            return NodeState.RUNNING.words() + (status.lastPassAt() == null
                    ? ", no pass yet"
                    : ", last pass " + time(status.lastPassAt(), zone));
        }
        return NodeState.STOPPED.words();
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
     * A version in words.
     *
     * @param version the version; may be null
     * @return such as "version 1-SNAPSHOT", empty when there is none
     */
    public static String version(String version) {
        return version == null || version.isBlank() ? "" : "version " + version;
    }

    /**
     * How many nodes a machine has, in words.
     *
     * @param count the number of nodes
     * @return "No nodes", "1 node" or such as "2 nodes"
     */
    public static String nodeCount(int count) {
        return count == 0 ? NO_NODES : count == 1 ? "1 node" : count + " nodes";
    }

    /**
     * One line for a machine: its name, its state, and how many nodes it has when its software
     * answered.
     *
     * @param reading what was read of the machine
     * @return such as "kec-studio.local: version 1-SNAPSHOT, 2 nodes"
     */
    public static String machineLine(MachineReading reading) {
        StringBuilder line = new StringBuilder(reading.machine().shownName()).append(": ").append(machineState(reading));
        if (reading.state() == MachineState.INSTALLED) {
            line.append(", ").append(nodeCount(reading.nodes().size()).toLowerCase(Locale.ROOT));
        }
        return line.toString();
    }

    /**
     * One line for a node: its name, state, roles and counts, and whether it is in the fleet.
     *
     * @param status  the node's status
     * @param machine the state of the node's machine
     * @param inFleet whether the node is in the fleet
     * @param zone    the zone to show times in
     * @return such as "test-1: Stopped; Mail adapter, Scoring; 0 kouriers, …; in the fleet"
     */
    public static String nodeLine(NodeStatus status, MachineState machine, boolean inFleet, ZoneId zone) {
        return (status.node() == null ? "Unnamed node" : status.node()) + ": " + nodeState(status, machine, zone)
                + "; " + status.roles() + "; " + counts(status) + "; " + (inFleet ? IN_FLEET : NOT_IN_FLEET);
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
