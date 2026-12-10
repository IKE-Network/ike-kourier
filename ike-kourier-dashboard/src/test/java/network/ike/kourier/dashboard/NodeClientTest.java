package network.ike.kourier.dashboard;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The client against stand-in programs: the command lines it builds, what it refuses before any
 * process starts, how it reads {@code nodes}, and that a fleet configuration reaches a node on
 * its standard input, directly and through ssh.
 */
class NodeClientTest {

    private static final Machine LOCAL = new Machine("this-mac.local", true);
    private static final Machine STUDIO = new Machine("kec-studio.local", false);
    private static final Machine GRAPHLET = new Machine("graphlet.local", false);

    @TempDir
    Path work;

    private StandIns standIns;
    private NodeClient client;

    @BeforeEach
    void build() {
        standIns = new StandIns(work);
        client = new NodeClient(standIns.access());
    }

    @Test
    void aLocalCommandRunsTheNodeCommandDirectlyAndARemoteOneRunsSshWithTheFleetKey() throws NodeException {
        List<String> local = client.commandLine(LOCAL, NodeCommand.CREATE, "test-1", "kernel", "curator");
        assertEquals(List.of(standIns.access().nodeCommand().toString(), "--node", "test-1", "create", "kernel",
                "curator"), local);

        List<String> remote = client.commandLine(STUDIO, NodeCommand.STATUS, "test-2");
        assertEquals(List.of(standIns.access().ssh().toString(), "-i", standIns.access().fleetKey().toString(),
                "-o", "BatchMode=yes", "-o", "IdentitiesOnly=yes", "-o", "IdentityAgent=none",
                "-o", "ConnectTimeout=5", "--", "kec-studio.local",
                "\"$HOME/.ike/kourier/bin/kourier\" '--node' 'test-2' 'status'"), remote);

        assertEquals("\"$HOME/.ike/kourier/bin/kourier\" 'nodes'",
                client.commandLine(STUDIO, NodeCommand.NODES, null).getLast());
    }

    @Test
    void aBadNameRoleOrArgumentIsRefusedBeforeAnyProcessStarts() {
        standIns.software(LOCAL);
        List<NodeException> refused = new ArrayList<>();
        refused.add(assertThrows(NodeException.class, () -> client.run(LOCAL, NodeCommand.STATUS, "Test One")));
        refused.add(assertThrows(NodeException.class, () -> client.run(LOCAL, NodeCommand.STATUS, "-x")));
        refused.add(assertThrows(NodeException.class, () -> client.run(LOCAL, NodeCommand.STATUS, null)));
        refused.add(assertThrows(NodeException.class, () -> client.run(LOCAL, NodeCommand.NODES, "test-1")));
        refused.add(assertThrows(NodeException.class, () -> client.run(LOCAL, NodeCommand.CREATE, "test-1")));
        refused.add(assertThrows(NodeException.class,
                () -> client.launchTest(STUDIO, "test-1", "junk; rm -rf /")));
        refused.add(assertThrows(NodeException.class,
                () -> client.run(new Machine("-oProxyCommand=evil", false), NodeCommand.NODES, null)));
        refused.add(assertThrows(NodeException.class, () -> NodeRole.of("juggler")));
        for (NodeException e : refused) {
            assertEquals(NodeException.Kind.REFUSED, e.kind(), e.getMessage());
        }
        assertEquals(List.of(), standIns.nodeLog(LOCAL));
        assertEquals(List.of(), standIns.sshLog());
    }

    @Test
    void nodesReadsEveryNodeOfAMachineAndNoneWhenItHasNone() throws NodeException {
        standIns.software(STUDIO);
        assertEquals(List.of(), client.nodes(STUDIO));
        assertEquals(MachineState.INSTALLED, client.read(STUDIO).state());

        standIns.node(STUDIO, "alpha", true, NodeRole.MAIL_ADAPTER, NodeRole.SCORING);
        standIns.node(STUDIO, "beta", false, NodeRole.KERNEL);
        List<NodeStatus> nodes = client.nodes(STUDIO);
        assertEquals(List.of("alpha", "beta"), nodes.stream().map(NodeStatus::node).toList());
        assertEquals(NodeState.RUNNING, nodes.get(0).state());
        assertEquals(NodeState.STOPPED, nodes.get(1).state());
        assertTrue(nodes.get(0).takesMail());
        assertFalse(nodes.get(1).takesMail());

        // Fields the dashboard does not know are passed over.
        standIns.beside(STUDIO, "nodes.json", "[" + StandIns.RUNNING + "]");
        NodeStatus parsed = client.nodes(STUDIO).getFirst();
        assertEquals("test-2", parsed.node());
        assertEquals(1, parsed.outstanding());
    }

    @Test
    void aMachineWithoutTheSoftwareOrThatCannotBeReachedIsAReadingNotAFailure() {
        assertEquals(MachineState.NOT_INSTALLED, client.read(LOCAL).state());
        assertEquals(MachineState.NOT_INSTALLED, client.read(STUDIO).state());
        standIns.unreachable("graphlet.local", true);
        MachineReading unreachable = client.read(GRAPHLET);
        assertEquals(MachineState.UNREACHABLE, unreachable.state());
        assertTrue(unreachable.failure().contains("could not be reached"), unreachable.failure());
    }

    @Test
    void aFleetConfigurationReachesTheNodeOnItsStandardInputHereAndOverSsh() throws NodeException {
        standIns.node(LOCAL, "here", false, NodeRole.KERNEL);
        standIns.node(STUDIO, "there", false, NodeRole.SCORING);
        String configuration = "{\"nodes\":[{\"host\":\"kec-studio.local\",\"note\":\"it's \\\"quoted\\\" $HOME\"}]}";
        client.applyFleet(LOCAL, "here", configuration);
        client.applyFleet(STUDIO, "there", configuration);
        assertEquals(configuration, standIns.received(LOCAL, "here"));
        assertEquals(configuration, standIns.received(STUDIO, "there"));
        // Never on a command line.
        for (String line : standIns.sshLog()) {
            assertFalse(line.contains("nodes\""), line);
        }
        assertEquals("\"$HOME/.ike/kourier/bin/kourier\" '--node' 'there' 'apply-fleet'",
                standIns.sshLog().getLast());
        assertFalse(new String(configuration.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8).isEmpty());
    }

    @Test
    void createCardStartStopLaunchAndRemoveRunTheNodesCommands() throws NodeException {
        standIns.software(STUDIO);
        client.create(STUDIO, "alpha", List.of(NodeRole.MAIL_ADAPTER, NodeRole.SCORING));
        assertEquals(List.of("mail-adapter", "scoring"), standIns.roles(STUDIO, "alpha"));
        assertTrue(client.card(STUDIO, "alpha").contains("\"node\":\"alpha\""));
        client.start(STUDIO, "alpha");
        assertTrue(standIns.running(STUDIO, "alpha"));
        assertEquals(StandIns.LAUNCHED, client.launchTest(STUDIO, "alpha", "junk"));
        NodeException running = assertThrows(NodeException.class, () -> client.remove(STUDIO, "alpha"));
        assertTrue(running.getMessage().contains("Stop it before removing it"), running.getMessage());
        client.stop(STUDIO, "alpha");
        client.remove(STUDIO, "alpha");
        assertFalse(standIns.exists(STUDIO, "alpha"));

        standIns.node(STUDIO, "beta", false, NodeRole.KERNEL);
        NodeException noAdapter = assertThrows(NodeException.class, () -> client.launchTest(STUDIO, "beta", "junk"));
        assertEquals(NodeException.Kind.FAILED, noAdapter.kind());
        assertTrue(noAdapter.getMessage().contains("no mail adapter"), noAdapter.getMessage());
    }

    @Test
    void aCommandThatHangsIsStoppedAtItsTimeLimit() {
        NodeClient quick = new NodeClient(standIns.access(Duration.ofMillis(800)));
        standIns.software(LOCAL);
        standIns.beside(LOCAL, "hang", "");
        long started = System.nanoTime();
        NodeException e = assertThrows(NodeException.class, () -> quick.nodes(LOCAL));
        assertEquals(NodeException.Kind.TIMED_OUT, e.kind());
        assertTrue(Duration.ofNanos(System.nanoTime() - started).toSeconds() < 10);
    }

    @Test
    void installRunsTheScriptOfThatMachineAndPassesOnItsLines() throws NodeException {
        standIns.installScript(STUDIO, false);
        List<String> lines = new ArrayList<>();
        client.install(STUDIO, lines::add);
        assertTrue(lines.contains("Building the node"), lines.toString());
        assertTrue(lines.contains("Installed the node"), lines.toString());
        assertEquals(MachineState.INSTALLED, client.read(STUDIO).state());

        standIns.installScript(GRAPHLET, true);
        NodeException failed = assertThrows(NodeException.class, () -> client.install(GRAPHLET, null));
        assertTrue(failed.getMessage().contains("the build failed"), failed.getMessage());
    }
}
