package network.ike.kourier.dashboard;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The fleet's list of stations, the configuration given to them, and the operations that change
 * the fleet, all against stand-in programs.
 */
class FleetOperationsTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @TempDir
    Path work;

    private StandIns standIns;
    private Fleet fleet;
    private StationClient client;
    private FleetMembers members;
    private FleetOperations operations;
    private Machine local;
    private Machine studio;
    private Machine graphlet;

    @BeforeEach
    void build() throws IOException {
        standIns = new StandIns(work);
        Path peers = Files.writeString(work.resolve("peers.conf"), "kec-studio.local\ngraphlet.local\n");
        fleet = new Fleet(peers, () -> "this-mac");
        client = new StationClient(standIns.access());
        members = new FleetMembers(standIns.membersFile());
        operations = new FleetOperations(fleet, client, members);
        local = fleet.local();
        studio = fleet.find("kec-studio.local").orElseThrow();
        graphlet = fleet.find("graphlet.local").orElseThrow();
    }

    private JsonNode received(Machine machine, String station) {
        String text = standIns.received(machine, station);
        assertTrue(text != null, "station " + station + " was given no configuration");
        return JSON.readTree(text);
    }

    @Test
    void theListOfStationsIsEmptyWithoutItsFileAndIsWrittenWithItsFolder() throws StationException {
        assertEquals(List.of(), members.read());
        assertFalse(Files.exists(standIns.membersFile().getParent()));
        assertTrue(members.add(new StationRef(studio, "alpha")));
        assertFalse(members.add(new StationRef(studio, "alpha")), "a station is listed once");
        assertTrue(members.add(new StationRef(local, "beta")));
        assertEquals(List.of("alpha", "beta"), new FleetMembers(standIns.membersFile()).read().stream()
                .map(FleetMembers.Member::station).toList());
        assertTrue(members.contains(new StationRef(studio, "alpha")));
        assertTrue(members.remove(new StationRef(studio, "alpha")));
        assertFalse(members.remove(new StationRef(studio, "alpha")));
        assertEquals(1, members.read().size());
    }

    @Test
    void aListOfStationsThatCannotBeReadIsAFailureNotAnEmptyFleet() throws IOException {
        Files.createDirectories(standIns.membersFile().getParent());
        Files.writeString(standIns.membersFile(), "{\"not\":\"a list\"}");
        assertThrows(StationException.class, members::read);
        Files.writeString(standIns.membersFile(), "[{\"host\":\"kec-studio.local\"}]");
        assertThrows(StationException.class, members::read);
    }

    @Test
    void theTestFleetIsTwoStationsOnThisMacThatShareTheConfigurationAndRun() throws StationException {
        standIns.software(local);
        FleetOperations.Outcome outcome = operations.createTestFleet();
        assertTrue(outcome.succeeded(), outcome.words());

        assertEquals(List.of("mail-adapter", "scoring"), standIns.roles(local, "test-1"));
        assertEquals(List.of("kernel", "curator"), standIns.roles(local, "test-2"));
        assertEquals(List.of("test-1", "test-2"), members.read().stream().map(FleetMembers.Member::station).toList());
        assertTrue(standIns.running(local, "test-1"));
        assertTrue(standIns.running(local, "test-2"));

        JsonNode given = received(local, "test-1");
        assertEquals(standIns.received(local, "test-1"), standIns.received(local, "test-2"));
        assertEquals(2, given.get("stations").size());
        for (JsonNode card : given.get("stations")) {
            // This Mac is not in the peers file, so the others reach it by its .local name.
            assertEquals("this-mac.local", card.get("host").asString());
        }

        // A second time reuses the stations it made.
        assertTrue(operations.createTestFleet().succeeded());
        assertEquals(2, members.read().size());
    }

    @Test
    void aStationAddedOnAnotherMachineJoinsTheConfigurationOfEveryStation() throws StationException {
        standIns.software(local);
        operations.createTestFleet();
        standIns.software(studio);
        FleetOperations.Outcome added = operations.addStation(studio, "studio-1", Set.of(ServiceKind.SCORING));
        assertTrue(added.succeeded(), added.words());
        assertEquals(List.of("scoring"), standIns.roles(studio, "studio-1"));
        assertTrue(standIns.running(studio, "studio-1"));

        JsonNode atStudio = received(studio, "studio-1");
        assertEquals(3, atStudio.get("stations").size());
        assertEquals(standIns.received(studio, "studio-1"), standIns.received(local, "test-1"));
        JsonNode studioCard = atStudio.get("stations").get(2);
        assertEquals("studio-1", studioCard.get("station").asString());
        assertEquals("kec-studio.local", studioCard.get("host").asString());

        FleetOperations.Outcome twice = operations.addStation(studio, "studio-1", Set.of(ServiceKind.KERNEL));
        assertFalse(twice.succeeded());
        assertTrue(twice.words().contains("already has a station called studio-1"), twice.words());
        assertFalse(operations.addStation(studio, "Bad Name", Set.of(ServiceKind.KERNEL)).succeeded());
        assertFalse(operations.addStation(studio, "studio-2", Set.of()).succeeded());
        assertFalse(standIns.exists(studio, "studio-2"));
    }

    @Test
    void aMachineThatCannotBeReachedIsLeftOutAndNamedAndTheOthersAreStillGivenTheConfiguration()
            throws StationException {
        standIns.station(local, "here", false, ServiceKind.KERNEL);
        standIns.station(studio, "studio-1", false, ServiceKind.SCORING);
        standIns.station(graphlet, "graphlet-1", false, ServiceKind.CURATOR);
        members.add(new StationRef(local, "here"));
        members.add(new StationRef(studio, "studio-1"));
        members.add(new StationRef(graphlet, "graphlet-1"));
        standIns.unreachable("graphlet.local", true);

        FleetConfigurator.Applied applied = new FleetConfigurator(fleet, client, members).apply();
        assertFalse(applied.complete());
        assertEquals(2, applied.stations());
        assertEquals(2, applied.given().size());
        assertEquals(1, applied.skipped().size());
        assertTrue(applied.summary().contains("graphlet-1"), applied.summary());

        JsonNode document = received(studio, "studio-1");
        assertEquals(2, document.get("stations").size());
        assertEquals(applied.document(), standIns.received(local, "here"));
        assertNull(standIns.received(graphlet, "graphlet-1"));
        for (JsonNode card : document.get("stations")) {
            assertFalse(card.get("host").asString().isEmpty());
            assertFalse(card.get("station").asString().equals("graphlet-1"));
        }
    }

    @Test
    void takingAStationOutOfTheFleetKeepsItAndGivesTheRestTheirConfiguration() throws StationException {
        standIns.software(local);
        operations.createTestFleet();
        StationRef first = new StationRef(local, "test-1");
        FleetOperations.Outcome left = operations.leave(first);
        assertTrue(left.succeeded(), left.words());
        assertTrue(standIns.exists(local, "test-1"));
        assertEquals(1, received(local, "test-2").get("stations").size());
        assertFalse(operations.leave(first).succeeded());

        FleetOperations.Outcome joined = operations.join(first);
        assertTrue(joined.succeeded(), joined.words());
        assertEquals(2, received(local, "test-2").get("stations").size());
        assertFalse(operations.join(new StationRef(local, "nobody")).succeeded());
    }

    @Test
    void updatingTheFleetReinstallsEveryMachineAndRestartsOnlyTheStationsThatWereRunning() throws StationException {
        standIns.station(local, "here", true, ServiceKind.KERNEL);
        standIns.station(local, "resting", false, ServiceKind.CURATOR);
        standIns.station(studio, "studio-1", true, ServiceKind.SCORING);
        standIns.installScript(local, false);
        standIns.installScript(studio, false);
        standIns.unreachable("graphlet.local", true);
        List<String> printed = new java.util.ArrayList<>();
        FleetOperations.Outcome outcome = operations.updateFleet((machine, line) -> printed.add(machine.host() + " " + line));

        assertFalse(outcome.succeeded(), "graphlet.local could not be updated");
        assertTrue(outcome.words().contains("graphlet.local: not updated."), outcome.words());
        assertTrue(outcome.words().contains("this-mac: the station software was reinstalled; restarted here."),
                outcome.words());
        assertTrue(outcome.words().contains("kec-studio.local: the station software was reinstalled; restarted studio-1."),
                outcome.words());
        assertEquals(2, standIns.installLog().size());
        assertTrue(printed.contains("kec-studio.local Installed the station"), printed.toString());

        List<String> log = standIns.stationLog(local);
        int stop = log.lastIndexOf("--station here stop");
        assertTrue(stop >= 0 && stop < log.lastIndexOf("--station here start"), log.toString());
        assertFalse(log.contains("--station resting stop") || log.contains("--station resting start"), log.toString());
        assertTrue(standIns.running(local, "here"));
        assertFalse(standIns.running(local, "resting"));
        assertTrue(standIns.running(studio, "studio-1"));

        standIns.unreachable("graphlet.local", false);
        FleetOperations.Outcome again = operations.updateFleet(null);
        assertTrue(again.succeeded(), again.words());
        assertTrue(again.words().contains("graphlet.local: has no station software"), again.words());
    }

    @Test
    void aFailedInstallIsNamedAndTheOtherMachinesAreStillUpdated() {
        standIns.station(local, "here", true, ServiceKind.KERNEL);
        standIns.station(studio, "studio-1", true, ServiceKind.SCORING);
        standIns.installScript(local, true);
        standIns.installScript(studio, false);
        FleetOperations.Outcome outcome = operations.updateFleet(null);
        assertFalse(outcome.succeeded());
        assertTrue(outcome.words().contains("this-mac: not updated; the install failed."), outcome.words());
        assertTrue(outcome.words().contains("restarted studio-1"), outcome.words());
        assertFalse(standIns.stationLog(local).contains("--station here stop"), "a station whose install failed keeps running");
    }

    @Test
    void removingARunningStationStopsItDeletesItAndGivesTheRestTheirConfiguration() throws StationException {
        standIns.software(local);
        operations.createTestFleet();
        FleetOperations.Outcome removed = operations.removeStation(new StationRef(local, "test-1"));
        assertTrue(removed.succeeded(), removed.words());
        assertFalse(standIns.exists(local, "test-1"));
        assertEquals(List.of("test-2"), members.read().stream().map(FleetMembers.Member::station).toList());
        assertEquals(1, received(local, "test-2").get("stations").size());
        List<String> log = standIns.stationLog(local);
        int stop = log.indexOf("--station test-1 stop");
        assertTrue(stop >= 0 && stop < log.indexOf("--station test-1 remove"), log.toString());
    }
}
