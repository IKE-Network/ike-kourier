package network.ike.kourier.curator.view;

import network.ike.kourier.plugin.KourierPluginContext;
import network.ike.kourier.plugin.StationAddress;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The stations the view offers, from the fleet the Kourier Dashboard keeps. */
class FleetFileTest {

    @TempDir
    Path folder;

    @Test
    void aHostWithNoFleetOfItsOwnGivesTheHomeFolderAndTheStationsUnderIt() throws IOException {
        Path stations = folder.resolve(".ike").resolve("kourier").resolve("stations");
        Files.createFile(Files.createDirectories(stations.resolve("desk-1")).resolve("station.properties"));

        KourierPluginContext context = FleetFile.under(folder);
        assertEquals(folder, context.home());
        assertEquals(List.of(new StationAddress("localhost", "desk-1", true)), context.stations());

        // A station created since is there the next time the stations are asked for.
        Files.createFile(Files.createDirectories(stations.resolve("desk-2")).resolve("station.properties"));
        assertEquals(List.of(new StationAddress("localhost", "desk-1", true),
                new StationAddress("localhost", "desk-2", true)), context.stations());
    }

    @Test
    void thisMachinesStationsComeFirstAndAMemberThatIsNotANameIsLeftOut() throws IOException {
        Path stations = Files.createDirectories(folder.resolve("stations"));
        Files.createDirectory(stations.resolve("desk-1"));
        Path members = Files.writeString(folder.resolve("fleet-members.json"), """
                [{"host":"studio.example.org","station":"studio-1"},
                 {"host":"this-mac.local","station":"desk-1"},
                 {"host":"bad host","station":"x"}]""");

        assertEquals(List.of(new StationAddress("this-mac.local", "desk-1", true),
                        new StationAddress("studio.example.org", "studio-1", false)),
                FleetFile.stations(members, stations));
        assertEquals("desk-1 (this Mac)", FleetFile.stations(members, stations).getFirst().label());
    }

    @Test
    void aStationCreatedOnThisMachineIsListedWithNoFleetFile() throws IOException {
        Path stations = Files.createDirectories(folder.resolve("stations"));
        Files.createFile(Files.createDirectory(stations.resolve("desk-2")).resolve("station.properties"));
        Files.createFile(Files.createDirectory(stations.resolve("desk-1")).resolve("station.properties"));
        // A folder that is no station, and one whose name is no station's name, are left out.
        Files.createDirectory(stations.resolve("leftover"));
        Files.createFile(Files.createDirectory(stations.resolve("not a name")).resolve("station.properties"));

        List<StationAddress> read = FleetFile.stations(folder.resolve("missing.json"), stations);
        assertEquals(List.of(new StationAddress("localhost", "desk-1", true),
                new StationAddress("localhost", "desk-2", true)), read);
        assertEquals("desk-1 (this Mac)", read.getFirst().label());
    }

    @Test
    void aStationOfThisMachineThatTheFleetDoesNotNameIsListedBeforeOtherMachines() throws IOException {
        Path stations = Files.createDirectories(folder.resolve("stations"));
        Files.createFile(Files.createDirectory(stations.resolve("desk-1")).resolve("station.properties"));
        Files.createFile(Files.createDirectory(stations.resolve("desk-2")).resolve("station.properties"));
        Path members = Files.writeString(folder.resolve("fleet-members.json"), """
                [{"host":"studio.example.org","station":"studio-1"},
                 {"host":"this-mac.local","station":"desk-2"}]""");

        // The fleet's name for this machine is kept where the fleet gives one.
        assertEquals(List.of(new StationAddress("this-mac.local", "desk-2", true),
                        new StationAddress("localhost", "desk-1", true),
                        new StationAddress("studio.example.org", "studio-1", false)),
                FleetFile.stations(members, stations));
    }

    @Test
    void noFleetFileAndNoStationIsNoStations() {
        assertEquals(List.of(), FleetFile.stations(folder.resolve("missing.json"), folder));
        assertEquals(List.of(), FleetFile.stations(folder.resolve("missing.json"), folder.resolve("no-such-folder")));
    }
}
