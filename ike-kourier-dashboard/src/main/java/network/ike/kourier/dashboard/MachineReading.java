package network.ike.kourier.dashboard;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * What one reading of a machine found: its state, the status of each station on it when the station
 * software answered, and the failure in plain words when the reading failed.
 *
 * @param machine the machine
 * @param state   the machine's state
 * @param stations   the status of each station on the machine, in the software's order; empty unless it
 *                answered, or answered before and now fails to
 * @param failure why the reading failed, in plain words; null when it did not
 */
public record MachineReading(Machine machine, MachineState state, List<StationStatus> stations, String failure) {

    /**
     * Checks the machine and state and keeps the list unchangeable.
     *
     * @param machine the machine
     * @param state   the machine's state
     * @param stations   the status of each station, or null for none
     * @param failure the failure, or null
     */
    public MachineReading {
        Objects.requireNonNull(machine, "machine");
        Objects.requireNonNull(state, "state");
        stations = stations == null ? List.of() : List.copyOf(stations);
    }

    /**
     * A machine that has not been read yet.
     *
     * @param machine the machine
     * @return the reading
     */
    public static MachineReading checking(Machine machine) {
        return new MachineReading(machine, MachineState.CHECKING, List.of(), null);
    }

    /**
     * The status of one station on the machine.
     *
     * @param station the station's name
     * @return the status, empty when the machine has no station of that name
     */
    public Optional<StationStatus> station(String station) {
        return stations.stream().filter(status -> station.equals(status.station())).findFirst();
    }

    /**
     * The version of the station software, as the machine's stations report it.
     *
     * @return the version, empty when no station said
     */
    public String version() {
        return stations.stream().map(StationStatus::version).filter(version -> version != null && !version.isBlank())
                .findFirst().orElse("");
    }
}
