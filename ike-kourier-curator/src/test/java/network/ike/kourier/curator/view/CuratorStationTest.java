package network.ike.kourier.curator.view;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The stations the view offers, from the fleet the Kourier Dashboard keeps. */
class CuratorStationTest {

    @TempDir
    Path folder;

    @Test
    void thisMachinesStationsComeFirstAndAMemberThatIsNotANameIsLeftOut() throws IOException {
        Path stations = Files.createDirectories(folder.resolve("stations"));
        Files.createDirectory(stations.resolve("desk-1"));
        Path members = Files.writeString(folder.resolve("fleet-members.json"), """
                [{"host":"studio.example.org","station":"studio-1"},
                 {"host":"this-mac.local","station":"desk-1"},
                 {"host":"bad host","station":"x"}]""");

        assertEquals(List.of(new CuratorStation("this-mac.local", "desk-1", true),
                        new CuratorStation("studio.example.org", "studio-1", false)),
                CuratorStation.ofFleet(members, stations));
        assertEquals("desk-1 (this Mac)", CuratorStation.ofFleet(members, stations).getFirst().label());
    }

    @Test
    void noFleetFileIsNoStations() {
        assertEquals(List.of(), CuratorStation.ofFleet(folder.resolve("missing.json"), folder));
    }
}
