package network.ike.kourier.curator.view;

import network.ike.kourier.plugin.StationAddress;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * The stations of the fleet the Kourier Dashboard keeps on this machine, for the curator's view in a
 * window of its own: the dashboard gives its plugins the same stations itself.
 */
public final class FleetFile {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private FleetFile() {
    }

    /**
     * The stations of the fleet, this machine's first. A station is on this machine when its folder is
     * among this machine's stations.
     *
     * @param members  the Kourier Dashboard's fleet members file
     * @param stations this machine's stations folder
     * @return the stations; none when the file is missing
     * @throws UncheckedIOException if the file cannot be read or is not a list of members
     */
    public static List<StationAddress> stations(Path members, Path stations) {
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
        List<StationAddress> here = new ArrayList<>();
        List<StationAddress> elsewhere = new ArrayList<>();
        for (JsonNode one : list) {
            String host = one.path("host").asString("");
            String station = one.path("station").asString("");
            if (!StationAddress.isName(host) || !StationAddress.isName(station)) {
                continue;
            }
            boolean local = Files.isDirectory(stations.resolve(station));
            (local ? here : elsewhere).add(new StationAddress(host, station, local));
        }
        here.addAll(elsewhere);
        return List.copyOf(here);
    }
}
