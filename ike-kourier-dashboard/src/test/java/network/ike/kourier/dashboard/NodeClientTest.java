package network.ike.kourier.dashboard;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The client against stand-in programs, with no network: this machine's node is run directly, any
 * other machine's through ssh with the fleet key and nothing else, and every way a machine or its
 * node can fail is told apart. See {@link StandIns}.
 */
class NodeClientTest {

    private static final Machine LOCAL = new Machine("this-mac", true);
    private static final Machine STUDIO = new Machine("kec-studio.local", false);

    @TempDir
    Path work;

    private StandIns standIns;
    private NodeClient client;

    @BeforeEach
    void writeTheStandIns() {
        standIns = new StandIns(work);
        client = new NodeClient(standIns.access());
    }

    @Test
    void thisMachinesNodeIsRunDirectly() throws NodeException {
        standIns.node(LOCAL, StandIns.RUNNING);

        assertEquals(List.of(standIns.access().nodeCommand().toString(), "show", StandIns.KOURIER),
                client.commandLine(LOCAL, NodeCommand.SHOW, StandIns.KOURIER));
        MachineReading reading = client.read(LOCAL);

        assertEquals(NodeState.RUNNING, reading.state());
        assertEquals(3, reading.status().kouriers());
        assertNull(reading.failure());
        assertEquals(List.of("status"), standIns.nodeLog(LOCAL));
        assertEquals(List.of(), standIns.sshLog(), "ssh is not used for this machine");
    }

    @Test
    void anotherMachinesNodeIsRunOverSshWithTheFleetKeyAndNothingElse() throws NodeException {
        standIns.node(STUDIO, StandIns.RUNNING);
        NodeAccess access = standIns.access();

        String chain = client.show(STUDIO, StandIns.KOURIER);

        assertEquals("commit 1\ncommit 2\n", chain, "the chain is passed on as is");
        assertEquals(List.of("CALL", "-i", access.fleetKey().toString(),
                        "-o", "BatchMode=yes", "-o", "IdentitiesOnly=yes", "-o", "IdentityAgent=none",
                        "-o", "ConnectTimeout=5", "--", "kec-studio.local",
                        "\"$HOME/.ike/kourier/bin/kourier\" 'show' '" + StandIns.KOURIER + "'"),
                standIns.sshLog());
        assertEquals(List.of("show " + StandIns.KOURIER), standIns.nodeLog(STUDIO));
        List<String> line = client.commandLine(STUDIO, NodeCommand.STATUS);
        assertEquals(access.ssh().toString(), line.get(0));
        assertEquals("\"$HOME/.ike/kourier/bin/kourier\" 'status'", line.get(line.size() - 1));
    }

    @Test
    void statusAndKouriersAreReadFromWhatTheNodePrints() throws NodeException {
        standIns.node(STUDIO, StandIns.RUNNING);

        NodeStatus status = client.status(STUDIO);
        List<KourierRow> rows = client.kouriers(STUDIO);

        assertEquals("1-SNAPSHOT", status.version());
        assertEquals(1, status.stations().size());
        assertEquals(2, rows.size());
        assertEquals("Draft agenda for Thursday", rows.get(0).subject());
    }

    @Test
    void eachStateOfAMachineIsToldApart() {
        Machine unreachable = new Machine("away.local", false);
        Machine bare = new Machine("bare.local", false);
        Machine fresh = new Machine("fresh.local", false);
        Machine stopped = new Machine("stopped.local", false);
        Machine broken = new Machine("broken.local", false);
        standIns.unreachable("away.local", true);
        standIns.node(fresh, StandIns.NOT_INITIALISED);
        standIns.node(stopped, StandIns.STOPPED);
        standIns.node(STUDIO, StandIns.RUNNING);
        standIns.node(broken, "Usage: kourier <command>");

        MachineReading away = client.read(unreachable);
        assertEquals(NodeState.UNREACHABLE, away.state());
        assertEquals("away.local could not be reached over ssh.\n"
                + "ssh: connect to host away.local port 22: Operation timed out", away.failure());

        MachineReading notInstalled = client.read(bare);
        assertEquals(NodeState.NOT_INSTALLED, notInstalled.state());
        assertNull(notInstalled.failure(), "a machine without a node has not failed");

        assertEquals(NodeState.NOT_INSTALLED, client.read(LOCAL).state(), "this machine has no node command file");
        assertEquals(List.of(), standIns.nodeLog(LOCAL));

        assertEquals(NodeState.NOT_INITIALISED, client.read(fresh).state());
        assertEquals(NodeState.STOPPED, client.read(stopped).state());
        assertEquals(NodeState.RUNNING, client.read(STUDIO).state());

        MachineReading unreadable = client.read(broken);
        assertEquals(NodeState.FAILED, unreadable.state());
        assertTrue(unreadable.failure().startsWith("Could not read the node's status: it is not JSON"),
                unreadable.failure());
    }

    @Test
    void aFailingCommandIsToldWithItsExitCodeAndTheLastLinesOfStandardError() {
        standIns.node(STUDIO, StandIns.RUNNING);
        standIns.beside(STUDIO, "fail-status", "");

        NodeException failure = assertThrows(NodeException.class, () -> client.status(STUDIO));

        assertEquals(NodeException.Kind.FAILED, failure.kind());
        assertEquals("The node's command \"status\" on kec-studio.local failed (exit code 3).\n"
                + "noise before the failure\nstand-in node: status refused", failure.getMessage());
        assertEquals(NodeState.FAILED, client.read(STUDIO).state());
    }

    @Test
    void anArgumentThatIsNotAWordOrUuidIsRefusedBeforeAnythingRuns() {
        standIns.node(LOCAL, StandIns.RUNNING);
        standIns.node(STUDIO, StandIns.RUNNING);

        for (String argument : List.of("x'; rm -rf /; '", "a b", "$(id)", "", "../etc", "a/b", "é")) {
            for (Machine machine : List.of(LOCAL, STUDIO)) {
                NodeException refused = assertThrows(NodeException.class, () -> client.show(machine, argument));
                assertEquals(NodeException.Kind.REFUSED, refused.kind(), argument);
                assertTrue(refused.getMessage().endsWith("Nothing was run."), refused.getMessage());
            }
        }
        assertThrows(NodeException.class, () -> client.run(LOCAL, NodeCommand.STATUS, "extra"));
        assertThrows(NodeException.class, () -> client.run(LOCAL, NodeCommand.SHOW));
        NodeException host = assertThrows(NodeException.class,
                () -> client.status(new Machine("-oProxyCommand=evil", false)));
        assertEquals(NodeException.Kind.REFUSED, host.kind());
        assertThrows(NodeException.class, () -> client.status(new Machine("a host", false)));

        assertEquals(List.of(), standIns.sshLog(), "no ssh was started");
        assertEquals(List.of(), standIns.nodeLog(LOCAL), "no node command was started");
        assertEquals(List.of(), standIns.nodeLog(STUDIO));
    }

    @Test
    void aCommandThatHangsIsStoppedAtItsTimeLimit() {
        NodeClient impatient = new NodeClient(standIns.access(Duration.ofMillis(700)));
        standIns.node(LOCAL, StandIns.RUNNING);
        standIns.beside(LOCAL, "hang", "");
        standIns.hanging("kec-studio.local", true);

        long before = System.nanoTime();
        NodeException local = assertThrows(NodeException.class, () -> impatient.status(LOCAL));
        NodeException remote = assertThrows(NodeException.class, () -> impatient.status(STUDIO));
        Duration took = Duration.ofNanos(System.nanoTime() - before);

        assertEquals(NodeException.Kind.TIMED_OUT, local.kind());
        assertEquals("The node's command \"status\" on this-mac did not finish within 700 milliseconds"
                + " and was stopped.", local.getMessage());
        assertEquals(NodeException.Kind.TIMED_OUT, remote.kind());
        assertTrue(took.compareTo(Duration.ofSeconds(10)) < 0, "stopped long before the stand-in's 30 seconds: " + took);
        assertEquals(NodeState.FAILED, impatient.read(LOCAL).state());
    }

    @Test
    void initStartAndStopRunTheNodesCommandsAndPassOnWhatItPrints() throws NodeException {
        standIns.node(STUDIO, StandIns.NOT_INITIALISED);
        standIns.beside(STUDIO, "after-init.json", StandIns.STOPPED);
        standIns.beside(STUDIO, "after-start.json", StandIns.RUNNING);
        standIns.beside(STUDIO, "after-stop.json", StandIns.STOPPED);

        assertEquals("stand-in node: init done", client.init(STUDIO));
        assertEquals(NodeState.STOPPED, client.read(STUDIO).state());
        assertEquals("stand-in node: start done", client.start(STUDIO));
        assertEquals(NodeState.RUNNING, client.read(STUDIO).state());
        assertEquals("stand-in node: stop done", client.stop(STUDIO));
        assertEquals(NodeState.STOPPED, client.read(STUDIO).state());
        assertEquals("11111111-2222-3333-4444-555555555555", client.launchExample(STUDIO));

        assertEquals("22222222-2222-3333-4444-555555555555", client.launchTest(STUDIO, "junk"));

        List<String> ssh = standIns.sshLog();
        assertTrue(ssh.contains("\"$HOME/.ike/kourier/bin/kourier\" 'launch-example'"), ssh.toString());
        assertEquals("\"$HOME/.ike/kourier/bin/kourier\" 'launch-test' 'junk'", ssh.get(ssh.size() - 1));
        NodeException refused = assertThrows(NodeException.class, () -> client.launchTest(STUDIO, "junk; rm"));
        assertEquals(NodeException.Kind.REFUSED, refused.kind());
        assertEquals(ssh.size(), standIns.sshLog().size(), "nothing ran for the refused word");
    }

    @Test
    void aStartThatFailsSaysWhy() {
        standIns.node(LOCAL, StandIns.STOPPED);
        standIns.beside(LOCAL, "fail-start", "");
        standIns.beside(LOCAL, "fail-stop", "");
        standIns.beside(LOCAL, "fail-init", "");

        NodeException start = assertThrows(NodeException.class, () -> client.start(LOCAL));
        assertEquals("The node's command \"start\" on this-mac failed (exit code 3).\n"
                + "noise before the failure\nstand-in node: start refused", start.getMessage());
        assertTrue(assertThrows(NodeException.class, () -> client.stop(LOCAL)).getMessage()
                .contains("stand-in node: stop refused"));
        assertTrue(assertThrows(NodeException.class, () -> client.init(LOCAL)).getMessage()
                .contains("stand-in node: init refused"));

        Machine bare = new Machine("bare.local", false);
        NodeException notInstalled = assertThrows(NodeException.class, () -> client.start(bare));
        assertEquals(NodeException.Kind.NOT_INSTALLED, notInstalled.kind());
        assertEquals("No node is installed on bare.local.", notInstalled.getMessage());
    }

    @Test
    void installRunsTheInstallScriptAndPassesItsLinesOnAsTheyArrive() throws NodeException {
        standIns.installScript(LOCAL, false);
        standIns.installScript(STUDIO, false);
        List<String> lines = Collections.synchronizedList(new ArrayList<>());

        assertEquals(List.of("/bin/sh", standIns.access().installScript().toString()), client.installLine(LOCAL));
        client.install(LOCAL, lines::add);
        String printed = client.install(STUDIO, null);

        assertTrue(lines.containsAll(List.of("Building the node", "a warning from the build", "Installed the node")),
                lines.toString());
        assertEquals("Building the node\nInstalled the node\n", printed);
        assertEquals(2, standIns.installLog().size());
        assertEquals(standIns.access().installScript().toString(), standIns.installLog().get(0));
        List<String> ssh = standIns.sshLog();
        assertEquals("/bin/sh \"$HOME/ike-dev/ike-kourier/scripts/install-node.sh\"", ssh.get(ssh.size() - 1));
        assertEquals("kec-studio.local", ssh.get(ssh.size() - 2));
        assertEquals(NodeState.NOT_INITIALISED, client.read(LOCAL).state(), "the node is there after the install");
        assertEquals(NodeState.NOT_INITIALISED, client.read(STUDIO).state());
    }

    @Test
    void anInstallThatFailsOrHasNoScriptSaysWhy() {
        standIns.installScript(STUDIO, true);

        NodeException failed = assertThrows(NodeException.class, () -> client.install(STUDIO, null));
        assertEquals("The install on kec-studio.local failed (exit code 1).\n"
                + "a warning from the build\nstand-in install: the build failed", failed.getMessage());

        NodeException missing = assertThrows(NodeException.class, () -> client.install(LOCAL, null));
        assertEquals(NodeException.Kind.FAILED, missing.kind());
        assertTrue(missing.getMessage().startsWith("The install script is not on this-mac: "), missing.getMessage());

        standIns.unreachable("away.local", true);
        NodeException away = assertThrows(NodeException.class,
                () -> client.install(new Machine("away.local", false), null));
        assertEquals(NodeException.Kind.UNREACHABLE, away.kind());
        assertEquals(NodeState.NOT_INSTALLED, client.read(STUDIO).state());
    }

    @Test
    void aSecondInstallOnAMachineIsRefusedWhileOneIsUnderWay() throws Exception {
        standIns.installScript(STUDIO, false);
        standIns.hanging("kec-studio.local", true);
        NodeClient impatient = new NodeClient(new NodeAccess(standIns.access().ssh(), standIns.access().fleetKey(),
                standIns.access().nodeCommand(), standIns.access().installScript(), NodeAccess.INSTALL_SCRIPT,
                Duration.ofSeconds(5), Duration.ofSeconds(3)));
        CountDownLatch started = new CountDownLatch(1);
        CompletableFuture<NodeException> first = new CompletableFuture<>();
        Thread.ofVirtual().start(() -> {
            started.countDown();
            try {
                impatient.install(STUDIO, null);
                first.complete(null);
            } catch (NodeException e) {
                first.complete(e);
            }
        });
        assertTrue(started.await(5, TimeUnit.SECONDS));
        NodeException second = null;
        for (int tries = 0; tries < 200 && second == null; tries++) {
            if (standIns.sshLog().isEmpty()) {
                Thread.sleep(10);
                continue;
            }
            second = assertThrows(NodeException.class, () -> impatient.install(STUDIO, null));
        }

        assertEquals(NodeException.Kind.REFUSED, second.kind());
        assertEquals("An install is already under way on kec-studio.local. Nothing was run.", second.getMessage());
        assertEquals(NodeException.Kind.TIMED_OUT, first.get(20, TimeUnit.SECONDS).kind());
        assertEquals(1, standIns.sshLog().stream().filter("CALL"::equals).count(), "one install was started");
        assertFalse(standIns.installLog().size() > 1);
    }
}
