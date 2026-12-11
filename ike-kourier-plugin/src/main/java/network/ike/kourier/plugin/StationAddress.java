package network.ike.kourier.plugin;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Where a station of the fleet is: its machine and its name.
 *
 * @param host    the machine's host name, as ssh is given it
 * @param station the station's name
 * @param local   whether the station is on this machine
 */
public record StationAddress(String host, String station, boolean local) {

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*");

    /**
     * Checks the host and the station's name are of the form a station's command is given.
     *
     * @param host    the host
     * @param station the station
     * @param local   whether it is on this machine
     * @throws IllegalArgumentException if either is not
     */
    public StationAddress {
        Objects.requireNonNull(host, "host");
        Objects.requireNonNull(station, "station");
        if (!isName(host)) {
            throw new IllegalArgumentException("\"" + host + "\" is not a host name ssh may be given.");
        }
        if (!isName(station)) {
            throw new IllegalArgumentException("\"" + station + "\" is not a station's name.");
        }
    }

    /**
     * Whether a word is of the form a host or a station's name has.
     *
     * @param word the word
     * @return true for letters, digits, dots, underscores and hyphens, starting with a letter or digit
     */
    public static boolean isName(String word) {
        return word != null && NAME.matcher(word).matches();
    }

    /**
     * The name a person reads for the station.
     *
     * @return such as "macbook-1 (this Mac)" or "studio-1 on kec-studio.local"
     */
    public String label() {
        return local ? station + " (this Mac)" : station + " on " + host;
    }
}
