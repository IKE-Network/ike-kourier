package network.ike.kourier.dashboard;

import java.util.Locale;
import java.util.Objects;

/**
 * One machine of the fleet: its host name as {@code peers.conf} writes it, and whether it is the
 * machine the dashboard runs on.
 *
 * @param host  the host name, such as {@code kec-studio.local}
 * @param local whether this is the machine the dashboard runs on, which is reached without ssh
 */
public record Machine(String host, boolean local) {

    /**
     * Checks the host name.
     *
     * @param host  the host name
     * @param local whether this is the machine the dashboard runs on
     */
    public Machine {
        Objects.requireNonNull(host, "host");
        if (host.isBlank()) {
            throw new IllegalArgumentException("A machine needs a host name");
        }
    }

    /**
     * The name a person reads: the host name, with "(this Mac)" after the machine the dashboard
     * runs on.
     *
     * @return the name
     */
    public String shownName() {
        return local ? host + " (this Mac)" : host;
    }

    /**
     * A host name reduced to what two spellings of one machine share: lower case, without a
     * trailing {@code .local}.
     *
     * @param host a host name
     * @return the reduced name
     */
    public static String plainName(String host) {
        String name = host.strip().toLowerCase(Locale.ROOT);
        if (name.endsWith(".")) {
            name = name.substring(0, name.length() - 1);
        }
        return name.endsWith(".local") ? name.substring(0, name.length() - ".local".length()) : name;
    }
}
