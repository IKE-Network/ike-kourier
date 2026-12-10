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
 * The fleet's list of nodes, the configuration given to them, and the operations that change
 * the fleet, all against stand-in programs.
 */
class FleetOperationsTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @TempDir
    Path work;

    private StandIns standIns;
    private Fleet fleet;
    private NodeClient client;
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
        client = new NodeClient(standIns.access());
        members = new FleetMembers(standIns.membersFile());
        operations = new FleetOperations(fleet, client, members);
        local = fleet.local();
        studio = fleet.find("kec-studio.local").orElseThrow();
        graphlet = fleet.find("graphlet.local").orElseThrow();
    }

    private JsonNode received(Machine machine, String node) {
        String text = standIns.received(machine, node);
        assertTrue(text != null, "node " + node + " was given no configuration");
        return JSON.readTree(text);
    }

    @Test
    void theListOfNodesIsEmptyWithoutItsFileAndIsWrittenWithItsFolder() throws NodeException {
        assertEquals(List.of(), members.read());
        assertFalse(Files.exists(standIns.membersFile().getParent()));
        assertTrue(members.add(new NodeRef(studio, "alpha")));
        assertFalse(members.add(new NodeRef(studio, "alpha")), "a node is listed once");
        assertTrue(members.add(new NodeRef(local, "beta")));
        assertEquals(List.of("alpha", "beta"), new FleetMembers(standIns.membersFile()).read().stream()
                .map(FleetMembers.Member::node).toList());
        assertTrue(members.contains(new NodeRef(studio, "alpha")));
        assertTrue(members.remove(new NodeRef(studio, "alpha")));
        assertFalse(members.remove(new NodeRef(studio, "alpha")));
        assertEquals(1, members.read().size());
    }

    @Test
    void aListOfNodesThatCannotBeReadIsAFailureNotAnEmptyFleet() throws IOException {
        Files.createDirectories(standIns.membersFile().getParent());
        Files.writeString(standIns.membersFile(), "{\"not\":\"a list\"}");
        assertThrows(NodeException.class, members::read);
        Files.writeString(standIns.membersFile(), "[{\"host\":\"kec-studio.local\"}]");
        assertThrows(NodeException.class, members::read);
    }

    @Test
    void theTestFleetIsTwoNodesOnThisMacThatShareTheConfigurationAndRun() throws NodeException {
        standIns.software(local);
        FleetOperations.Outcome outcome = operations.createTestFleet();
        assertTrue(outcome.succeeded(), outcome.words());

        assertEquals(List.of("mail-adapter", "scoring"), standIns.roles(local, "test-1"));
        assertEquals(List.of("kernel", "curator"), standIns.roles(local, "test-2"));
        assertEquals(List.of("test-1", "test-2"), members.read().stream().map(FleetMembers.Member::node).toList());
        assertTrue(standIns.running(local, "test-1"));
        assertTrue(standIns.running(local, "test-2"));

        JsonNode given = received(local, "test-1");
        assertEquals(standIns.received(local, "test-1"), standIns.received(local, "test-2"));
        assertEquals(2, given.get("nodes").size());
        for (JsonNode card : given.get("nodes")) {
            // This Mac is not in the peers file, so the others reach it by its .local name.
            assertEquals("this-mac.local", card.get("host").asString());
        }

        // A second time reuses the nodes it made.
        assertTrue(operations.createTestFleet().succeeded());
        assertEquals(2, members.read().size());
    }

    @Test
    void aNodeAddedOnAnotherMachineJoinsTheConfigurationOfEveryNode() throws NodeException {
        standIns.software(local);
        operations.createTestFleet();
        standIns.software(studio);
        FleetOperations.Outcome added = operations.addNode(studio, "studio-1", Set.of(NodeRole.SCORING));
        assertTrue(added.succeeded(), added.words());
        assertEquals(List.of("scoring"), standIns.roles(studio, "studio-1"));
        assertTrue(standIns.running(studio, "studio-1"));

        JsonNode atStudio = received(studio, "studio-1");
        assertEquals(3, atStudio.get("nodes").size());
        assertEquals(standIns.received(studio, "studio-1"), standIns.received(local, "test-1"));
        JsonNode studioCard = atStudio.get("nodes").get(2);
        assertEquals("studio-1", studioCard.get("node").asString());
        assertEquals("kec-studio.local", studioCard.get("host").asString());

        FleetOperations.Outcome twice = operations.addNode(studio, "studio-1", Set.of(NodeRole.KERNEL));
        assertFalse(twice.succeeded());
        assertTrue(twice.words().contains("already has a node called studio-1"), twice.words());
        assertFalse(operations.addNode(studio, "Bad Name", Set.of(NodeRole.KERNEL)).succeeded());
        assertFalse(operations.addNode(studio, "studio-2", Set.of()).succeeded());
        assertFalse(standIns.exists(studio, "studio-2"));
    }

    @Test
    void aMachineThatCannotBeReachedIsLeftOutAndNamedAndTheOthersAreStillGivenTheConfiguration()
            throws NodeException {
        standIns.node(local, "here", false, NodeRole.KERNEL);
        standIns.node(studio, "studio-1", false, NodeRole.SCORING);
        standIns.node(graphlet, "graphlet-1", false, NodeRole.CURATOR);
        members.add(new NodeRef(local, "here"));
        members.add(new NodeRef(studio, "studio-1"));
        members.add(new NodeRef(graphlet, "graphlet-1"));
        standIns.unreachable("graphlet.local", true);

        FleetConfigurator.Applied applied = new FleetConfigurator(fleet, client, members).apply();
        assertFalse(applied.complete());
        assertEquals(2, applied.nodes());
        assertEquals(2, applied.given().size());
        assertEquals(1, applied.skipped().size());
        assertTrue(applied.summary().contains("graphlet-1"), applied.summary());

        JsonNode document = received(studio, "studio-1");
        assertEquals(2, document.get("nodes").size());
        assertEquals(applied.document(), standIns.received(local, "here"));
        assertNull(standIns.received(graphlet, "graphlet-1"));
        for (JsonNode card : document.get("nodes")) {
            assertFalse(card.get("host").asString().isEmpty());
            assertFalse(card.get("node").asString().equals("graphlet-1"));
        }
    }

    @Test
    void takingANodeOutOfTheFleetKeepsItAndGivesTheRestTheirConfiguration() throws NodeException {
        standIns.software(local);
        operations.createTestFleet();
        NodeRef first = new NodeRef(local, "test-1");
        FleetOperations.Outcome left = operations.leave(first);
        assertTrue(left.succeeded(), left.words());
        assertTrue(standIns.exists(local, "test-1"));
        assertEquals(1, received(local, "test-2").get("nodes").size());
        assertFalse(operations.leave(first).succeeded());

        FleetOperations.Outcome joined = operations.join(first);
        assertTrue(joined.succeeded(), joined.words());
        assertEquals(2, received(local, "test-2").get("nodes").size());
        assertFalse(operations.join(new NodeRef(local, "nobody")).succeeded());
    }

    @Test
    void updatingTheFleetReinstallsEveryMachineAndRestartsOnlyTheNodesThatWereRunning() throws NodeException {
        standIns.node(local, "here", true, NodeRole.KERNEL);
        standIns.node(local, "resting", false, NodeRole.CURATOR);
        standIns.node(studio, "studio-1", true, NodeRole.SCORING);
        standIns.installScript(local, false);
        standIns.installScript(studio, false);
        standIns.unreachable("graphlet.local", true);
        List<String> printed = new java.util.ArrayList<>();
        FleetOperations.Outcome outcome = operations.updateFleet((machine, line) -> printed.add(machine.host() + " " + line));

        assertFalse(outcome.succeeded(), "graphlet.local could not be updated");
        assertTrue(outcome.words().contains("graphlet.local: not updated."), outcome.words());
        assertTrue(outcome.words().contains("this-mac: the node software was reinstalled; restarted here."),
                outcome.words());
        assertTrue(outcome.words().contains("kec-studio.local: the node software was reinstalled; restarted studio-1."),
                outcome.words());
        assertEquals(2, standIns.installLog().size());
        assertTrue(printed.contains("kec-studio.local Installed the node"), printed.toString());

        List<String> log = standIns.nodeLog(local);
        int stop = log.lastIndexOf("--node here stop");
        assertTrue(stop >= 0 && stop < log.lastIndexOf("--node here start"), log.toString());
        assertFalse(log.contains("--node resting stop") || log.contains("--node resting start"), log.toString());
        assertTrue(standIns.running(local, "here"));
        assertFalse(standIns.running(local, "resting"));
        assertTrue(standIns.running(studio, "studio-1"));

        standIns.unreachable("graphlet.local", false);
        FleetOperations.Outcome again = operations.updateFleet(null);
        assertTrue(again.succeeded(), again.words());
        assertTrue(again.words().contains("graphlet.local: has no node software"), again.words());
    }

    @Test
    void aFailedInstallIsNamedAndTheOtherMachinesAreStillUpdated() {
        standIns.node(local, "here", true, NodeRole.KERNEL);
        standIns.node(studio, "studio-1", true, NodeRole.SCORING);
        standIns.installScript(local, true);
        standIns.installScript(studio, false);
        FleetOperations.Outcome outcome = operations.updateFleet(null);
        assertFalse(outcome.succeeded());
        assertTrue(outcome.words().contains("this-mac: not updated; the install failed."), outcome.words());
        assertTrue(outcome.words().contains("restarted studio-1"), outcome.words());
        assertFalse(standIns.nodeLog(local).contains("--node here stop"), "a node whose install failed keeps running");
    }

    @Test
    void removingARunningNodeStopsItDeletesItAndGivesTheRestTheirConfiguration() throws NodeException {
        standIns.software(local);
        operations.createTestFleet();
        FleetOperations.Outcome removed = operations.removeNode(new NodeRef(local, "test-1"));
        assertTrue(removed.succeeded(), removed.words());
        assertFalse(standIns.exists(local, "test-1"));
        assertEquals(List.of("test-2"), members.read().stream().map(FleetMembers.Member::node).toList());
        assertEquals(1, received(local, "test-2").get("nodes").size());
        List<String> log = standIns.nodeLog(local);
        int stop = log.indexOf("--node test-1 stop");
        assertTrue(stop >= 0 && stop < log.indexOf("--node test-1 remove"), log.toString());
    }
}
