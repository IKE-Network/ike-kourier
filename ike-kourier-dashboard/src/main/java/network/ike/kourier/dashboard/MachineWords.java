package network.ike.kourier.dashboard;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * The words a person reads for a machine, its stations and their kouriers; the window and the
 * headless command say the same.
 */
public final class MachineWords {

    /** What is said of a station that is not in the fleet. */
    public static final String NOT_IN_FLEET = "not in the fleet";

    /** What is said of a station that is in the fleet. */
    public static final String IN_FLEET = "in the fleet";

    /** What is said of a machine that has the station software and no station. */
    public static final String NO_STATIONS = "No stations";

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
     * The state of a machine in words: the version of its station software where that is known, and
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
     * The state of a station in words, with the time of its last pass when it is running.
     *
     * @param status  the station's status
     * @param machine the state of the station's machine; a station of a machine that no longer answers is
     *                not answering, whatever it last said
     * @param zone    the zone to show the time in
     * @return such as "Running, last pass 2026-12-10 10:05:10"
     */
    public static String stationState(StationStatus status, MachineState machine, ZoneId zone) {
        if (machine != MachineState.INSTALLED) {
            return StationState.FAILED.words();
        }
        if (status.running()) {
            return StationState.RUNNING.words() + (status.lastPassAt() == null
                    ? ", no pass yet"
                    : ", last pass " + time(status.lastPassAt(), zone));
        }
        return StationState.STOPPED.words();
    }

    /**
     * The counts of a station in words.
     *
     * @param status the station's status
     * @return such as "3 kouriers, 1 waiting for the curator or in dialog, 0 set aside, 0 dead letters"
     */
    public static String counts(StationStatus status) {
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
     * How many stations a machine has, in words.
     *
     * @param count the number of stations
     * @return "No stations", "1 station" or such as "2 stations"
     */
    public static String stationCount(int count) {
        return count == 0 ? NO_STATIONS : count == 1 ? "1 station" : count + " stations";
    }

    /**
     * One line for a machine: its name, its state, and how many stations it has when its software
     * answered.
     *
     * @param reading what was read of the machine
     * @return such as "kec-studio.local: version 1-SNAPSHOT, 2 stations"
     */
    public static String machineLine(MachineReading reading) {
        StringBuilder line = new StringBuilder(reading.machine().shownName()).append(": ").append(machineState(reading));
        if (reading.state() == MachineState.INSTALLED) {
            line.append(", ").append(stationCount(reading.stations().size()).toLowerCase(Locale.ROOT));
        }
        return line.toString();
    }

    /**
     * One line for a station: its name, state, roles and counts, and whether it is in the fleet.
     *
     * @param status  the station's status
     * @param machine the state of the station's machine
     * @param inFleet whether the station is in the fleet
     * @param zone    the zone to show times in
     * @return such as "test-1: Stopped; Mail adapter, Scoring; 0 kouriers, …; in the fleet"
     */
    public static String stationLine(StationStatus status, MachineState machine, boolean inFleet, ZoneId zone) {
        return (status.station() == null ? "Unnamed station" : status.station()) + ": " + stationState(status, machine, zone)
                + "; " + status.roles() + "; " + counts(status) + "; " + (inFleet ? IN_FLEET : NOT_IN_FLEET);
    }

    /**
     * One line for a service.
     *
     * @param service the service
     * @return such as "Kernel (Kernel service) 0f3c…"
     */
    public static String service(Service service) {
        StringBuilder line = new StringBuilder(service.name().isEmpty() ? "Unnamed service" : service.name());
        if (!service.kind().isEmpty()) {
            line.append(" (").append(service.kind()).append(')');
        }
        if (!service.service().isEmpty()) {
            line.append("  ").append(service.service());
        }
        return line.toString();
    }
}
