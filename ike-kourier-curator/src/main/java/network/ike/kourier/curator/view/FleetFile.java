package network.ike.kourier.curator.view;

import network.ike.kourier.plugin.KourierPluginContext;
import network.ike.kourier.plugin.StationAddress;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * The stations the curator's view reads in a window of its own, or in a host that keeps no fleet of
 * its own: this machine's own stations, and those of the fleet the Kourier Dashboard keeps on this
 * machine. The dashboard gives its plugins its fleet's stations itself.
 */
public final class FleetFile {

    /**
     * The host of a station of this machine that no fleet names. The station's command is run on
     * this machine, never over ssh, so the name is not used to reach it.
     */
    static final String HERE = "localhost";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private FleetFile() {
    }

    /**
     * What a host that keeps no fleet of its own gives a view: the person's home folder, and the
     * stations {@link #stations} reads under it. Kourier Curator gives this, and so does any other
     * program that shows the view, such as a Komet plugin.
     *
     * @param home the person's home folder, under which {@code .ike/kourier} is
     * @return the home folder and its stations, which are read again each time they are asked for
     */
    public static KourierPluginContext under(Path home) {
        Path kourier = home.resolve(".ike").resolve("kourier");
        Path members = kourier.resolve("fleet-members.json");
        Path stations = kourier.resolve("stations");
        return new KourierPluginContext() {
            @Override
            public List<StationAddress> stations() {
                return FleetFile.stations(members, stations);
            }

            @Override
            public Path home() {
                return home;
            }
        };
    }

    /**
     * The stations, this machine's first. A station is on this machine when its folder is among this
     * machine's stations, and a station created on this machine is listed whether or not a fleet
     * names it: a machine with a station and no fleet still has a curator.
     *
     * @param members  the Kourier Dashboard's fleet members file
     * @param stations this machine's stations folder
     * @return the fleet's stations that are on this machine, then this machine's other stations in
     *         name order, then the fleet's stations on other machines; this machine's own alone when
     *         the file is missing
     * @throws UncheckedIOException if the file cannot be read or is not a list of members, or the
     *                              stations folder cannot be read
     */
    public static List<StationAddress> stations(Path members, Path stations) {
        List<StationAddress> here = new ArrayList<>();
        List<StationAddress> elsewhere = new ArrayList<>();
        Set<String> named = new HashSet<>();
        for (JsonNode one : members(members)) {
            String host = one.path("host").asString("");
            String station = one.path("station").asString("");
            if (!StationAddress.isName(host) || !StationAddress.isName(station)) {
                continue;
            }
            boolean local = Files.isDirectory(stations.resolve(station));
            (local ? here : elsewhere).add(new StationAddress(host, station, local));
            if (local) {
                named.add(station);
            }
        }
        for (String station : created(stations)) {
            if (!named.contains(station)) {
                here.add(new StationAddress(HERE, station, true));
            }
        }
        here.addAll(elsewhere);
        return List.copyOf(here);
    }

    /** The members the fleet file lists; none when there is no file. */
    private static List<JsonNode> members(Path members) {
        if (!Files.isRegularFile(members)) {
            return List.of();
        }
        try {
            List<JsonNode> list = new ArrayList<>();
            JSON.readTree(Files.readString(members)).forEach(list::add);
            return list;
        } catch (IOException | RuntimeException e) {
            throw new UncheckedIOException(new IOException("The fleet members file " + members
                    + " could not be read: " + e.getMessage(), e));
        }
    }

    /** The names of the stations created on this machine: the folders that have a settings file. */
    private static List<String> created(Path stations) {
        if (!Files.isDirectory(stations)) {
            return List.of();
        }
        try (Stream<Path> folders = Files.list(stations)) {
            return folders.filter(folder -> Files.isRegularFile(folder.resolve("station.properties")))
                    .map(folder -> folder.getFileName().toString())
                    .filter(StationAddress::isName)
                    .sorted()
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(new IOException("This machine's stations folder " + stations
                    + " could not be read: " + e.getMessage(), e));
        }
    }
}
