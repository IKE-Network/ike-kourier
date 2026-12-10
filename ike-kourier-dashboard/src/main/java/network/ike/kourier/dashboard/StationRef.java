package network.ike.kourier.dashboard;

import java.util.Objects;

/**
 * One station of the fleet: the machine it is on and its name there.
 *
 * @param machine the machine
 * @param station    the station's name on that machine, such as {@code test-1}
 */
public record StationRef(Machine machine, String station) {

    /**
     * Checks that nothing is missing.
     *
     * @param machine the machine
     * @param station    the station's name
     */
    public StationRef {
        Objects.requireNonNull(machine, "machine");
        Objects.requireNonNull(station, "station");
    }

    /**
     * The station as a person reads it.
     *
     * @return such as "test-1 on kec-studio.local"
     */
    public String label() {
        return station + " on " + machine.host();
    }
}
