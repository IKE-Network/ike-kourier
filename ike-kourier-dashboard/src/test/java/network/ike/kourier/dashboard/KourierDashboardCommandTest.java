package network.ike.kourier.dashboard;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The headless command against stand-in programs: what it prints and the exit codes it gives.
 */
class KourierDashboardCommandTest {

    @TempDir
    Path work;

    private StandIns standIns;
    private Fleet fleet;
    private StationClient client;
    private FleetMembers members;
    private ByteArrayOutputStream out;
    private ByteArrayOutputStream err;

    @BeforeEach
    void build() throws IOException {
        standIns = new StandIns(work);
        Path peers = Files.writeString(work.resolve("peers.conf"), "kec-studio.local\ngraphlet.local\n");
        fleet = new Fleet(peers, () -> "this-mac");
        client = new StationClient(standIns.access());
        members = new FleetMembers(standIns.membersFile());
    }

    private int run(String... args) {
        out = new ByteArrayOutputStream();
        err = new ByteArrayOutputStream();
        return KourierDashboardCommand.run(args, new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8), fleet, client, members,
                ZoneId.of("America/Los_Angeles"));
    }

    private String out() {
        return out.toString(StandardCharsets.UTF_8);
    }

    private String err() {
        return err.toString(StandardCharsets.UTF_8);
    }

    @Test
    void theTestFleetIsCreatedAndListedWithItsStationsInTheFleet() {
        standIns.software(fleet.local());
        standIns.unreachable("graphlet.local", true);
        assertEquals(0, run("create-test-fleet"), err());

        assertEquals(0, run("fleet"), err());
        String listing = out();
        assertTrue(listing.contains("test-1"), listing);
        assertTrue(listing.contains("test-2"), listing);
        assertTrue(listing.contains("Unreachable"), listing);
        assertTrue(listing.contains("Not installed"), listing);

        assertEquals(0, run("stations", "local"), err());
        assertTrue(out().contains("test-1") && out().contains("test-2"), out());
        assertEquals(0, run("status", "local", "test-2"), err());
        assertTrue(out().contains("test-2"), out());
        assertEquals(0, run("kouriers", "local", "test-2"), err());
        assertTrue(out().contains("Draft agenda for Thursday"), out());
        assertEquals(0, run("show", "local", "test-2", StandIns.KOURIER), err());
        assertEquals("commit 1\ncommit 2\n", out());
        assertEquals(0, run("launch-test", "local", "test-1", "critical"), err());
        assertEquals(StandIns.LAUNCHED, out().strip());
        assertEquals(1, run("launch-test", "local", "test-2", "critical"));
    }

    @Test
    void aStationIsAddedOnAnotherMachineTakenOutPutBackAndRemovedOnlyWithYes() throws StationException {
        Machine studio = fleet.find("kec-studio.local").orElseThrow();
        standIns.software(studio);
        assertEquals(0, run("add-station", "kec-studio.local", "studio-1", "kernel", "curator"), err());
        assertEquals(List.of("kernel", "curator"), standIns.roles(studio, "studio-1"));
        assertTrue(standIns.running(studio, "studio-1"));
        assertEquals(1, members.read().size());

        assertEquals(0, run("leave", "kec-studio.local", "studio-1"), err());
        assertEquals(0, members.read().size());
        assertTrue(standIns.exists(studio, "studio-1"));
        assertEquals(0, run("join", "kec-studio.local", "studio-1"), err());
        assertEquals(1, members.read().size());

        assertEquals(0, run("stop", "kec-studio.local", "studio-1"), err());
        assertFalse(standIns.running(studio, "studio-1"));
        assertEquals(0, run("start", "kec-studio.local", "studio-1"), err());

        assertEquals(2, run("remove-station", "kec-studio.local", "studio-1"));
        assertTrue(standIns.exists(studio, "studio-1"));
        assertEquals(0, run("remove-station", "kec-studio.local", "studio-1", "--yes"), err());
        assertFalse(standIns.exists(studio, "studio-1"));
        assertEquals(0, members.read().size());
    }

    @Test
    void misuseUnknownHostsAndFailuresHaveTheirExitCodes() {
        assertEquals(2, run());
        assertEquals(2, run("dance"));
        assertEquals(2, run("status", "local"));
        assertEquals(2, run("stations", "nowhere.example.org"));
        assertTrue(err().contains("No machine named nowhere.example.org"), err());
        assertEquals(1, run("add-station", "local", "Bad Name", "kernel"));
        assertEquals(1, run("add-station", "local", "fine", "juggler"));
        standIns.unreachable("graphlet.local", true);
        assertEquals(1, run("stations", "graphlet.local"));
        assertEquals(0, run("apply"), err());
        assertEquals(0, run("fleet"), err());
    }

    @Test
    void updateFleetReinstallsAndRestartsAndSelfUpdateOnlyChecks() {
        Machine local = fleet.local();
        standIns.station(local, "here", true, ServiceKind.KERNEL);
        standIns.installScript(local, false);
        standIns.unreachable("graphlet.local", true);
        Machine studio = fleet.find("kec-studio.local").orElseThrow();
        standIns.installScript(studio, false);
        standIns.station(studio, "studio-1", false, ServiceKind.SCORING);
        assertEquals(1, run("update-fleet"), "graphlet.local could not be reached");
        assertTrue(out().contains("this-mac: Installed the station"), out());
        assertTrue(err().contains("restarted here"), err());
        assertTrue(err().contains("graphlet.local: not updated."), err());
        standIns.unreachable("graphlet.local", false);
        assertEquals(0, run("update-fleet"), err());

        assertEquals(2, run("self-update"));
        assertEquals(2, run("self-update", "--now"));
    }

    @Test
    void installPrintsWhatTheScriptPrintsAndSaysWhenItIsDone() {
        Machine studio = fleet.find("kec-studio.local").orElseThrow();
        standIns.installScript(studio, false);
        assertEquals(0, run("install", "kec-studio.local"), err());
        assertTrue(out().contains("Building the station"), out());
        assertTrue(out().contains("The station software was installed on kec-studio.local."), out());
    }
}
