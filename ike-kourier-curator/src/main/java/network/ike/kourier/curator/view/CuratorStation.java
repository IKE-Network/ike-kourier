package network.ike.kourier.curator.view;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A station whose curator a person decides for: a station of the fleet, on this machine or on
 * another reached over ssh.
 *
 * @param host    the machine's host name, as ssh is given it
 * @param station the station's name
 * @param local   whether the station is on this machine
 */
public record CuratorStation(String host, String station, boolean local) {

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /**
     * Checks the host and the station's name are of the form the station's command is given.
     *
     * @param host    the host
     * @param station the station
     * @param local   whether it is on this machine
     * @throws IllegalArgumentException if either is not
     */
    public CuratorStation {
        Objects.requireNonNull(host, "host");
        Objects.requireNonNull(station, "station");
        if (!NAME.matcher(host).matches()) {
            throw new IllegalArgumentException("\"" + host + "\" is not a host name ssh may be given.");
        }
        if (!NAME.matcher(station).matches()) {
            throw new IllegalArgumentException("\"" + station + "\" is not a station's name.");
        }
    }

    /**
     * The name a person reads for the station.
     *
     * @return such as "macbook-1 (this Mac)" or "studio-1 on kec-studio.local"
     */
    public String label() {
        return local ? station + " (this Mac)" : station + " on " + host;
    }

    /**
     * The stations of the fleet, as the Kourier Dashboard keeps them, this machine's first. A station
     * is on this machine when its folder is among this machine's stations.
     *
     * @param members  the Kourier Dashboard's fleet members file
     * @param stations this machine's stations folder
     * @return the stations; none when the file is missing
     * @throws UncheckedIOException if the file cannot be read or is not a list of members
     */
    public static List<CuratorStation> ofFleet(Path members, Path stations) {
        if (!Files.isRegularFile(members)) {
            return List.of();
        }
        JsonNode list;
        try {
            list = JSON.readTree(Files.readString(members));
        } catch (IOException | RuntimeException e) {
            throw new UncheckedIOException(new IOException("The fleet members file " + members
                    + " could not be read: " + e.getMessage(), e));
        }
        List<CuratorStation> here = new ArrayList<>();
        List<CuratorStation> elsewhere = new ArrayList<>();
        for (JsonNode one : list) {
            String host = one.path("host").asString("");
            String station = one.path("station").asString("");
            if (!NAME.matcher(host).matches() || !NAME.matcher(station).matches()) {
                continue;
            }
            boolean local = Files.isDirectory(stations.resolve(station));
            (local ? here : elsewhere).add(new CuratorStation(host, station, local));
        }
        here.addAll(elsewhere);
        return List.copyOf(here);
    }
}
