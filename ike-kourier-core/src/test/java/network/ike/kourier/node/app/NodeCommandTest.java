package network.ike.kourier.node.app;

import network.ike.kourier.runner.PassReport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The node command against nodes in a temporary folder, with a stand-in for {@code launchctl}
 * that records what it is asked.
 */
class NodeCommandTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @TempDir
    Path folder;

    /** What one run of the command answered. */
    private record Answer(int exit, String out, String err) {
    }

    private KourierRoot root() {
        return new KourierRoot(folder.resolve("root"));
    }

    private LaunchAgent agent(NodeHome home) {
        Path launchctl = folder.resolve("launchctl");
        Path loaded = folder.resolve("loaded-" + home.name());
        try {
            if (!Files.exists(launchctl)) {
                // "print" succeeds only while the node's loaded marker exists.
                Files.writeString(launchctl, """
                        #!/bin/sh
                        echo "$@" >> "%s"
                        marker="%s/loaded-${2##*.kourier.test.}"
                        case "$1" in
                          print) test -f "$marker" ;;
                          bootstrap) name=${3##*.kourier.test.}; touch "%s/loaded-${name%%.plist}" ;;
                          bootout) rm -f "$marker" ;;
                        esac
                        """.formatted(folder.resolve("launchctl.calls"), folder, folder));
                Files.setPosixFilePermissions(launchctl, PosixFilePermissions.fromString("rwx------"));
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        assertTrue(loaded.getParent().equals(folder));
        return new LaunchAgent("network.ike.kourier.test." + home.name(), folder.resolve("agents"),
                launchctl.toString(), 501L);
    }

    private Answer run(String... args) {
        return runWith("", args);
    }

    private Answer runWith(String input, String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int exit = NodeCommand.run(args, root(), this::agent,
                new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)),
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
        return new Answer(exit, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    /** Collects the cards of some nodes into a fleet configuration and gives it to each. */
    private void applyFleet(String... nodes) throws IOException {
        ObjectNode fleet = JSON.createObjectNode();
        ArrayNode list = fleet.putArray("nodes");
        for (String node : nodes) {
            Answer card = run("--node", node, "card");
            assertEquals(0, card.exit(), card.err());
            list.add(JSON.readTree(card.out()));
        }
        for (String node : nodes) {
            Answer applied = runWith(JSON.writeValueAsString(fleet), "--node", node, "apply-fleet");
            assertEquals(0, applied.exit(), applied.err());
        }
    }

    @Test
    void aNodesHomeInTheSyncedFolderIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new NodeHome(Path.of("/Users/x/ike-dev/kourier")));
        assertThrows(IllegalArgumentException.class, () -> root().node("Not A Name"));
        assertThrows(IllegalArgumentException.class, () -> root().node("../escape"));
    }

    @Test
    void aMachineWithNoNodesListsNoneAndANodeThatDoesNotExistIsAFailure() throws IOException {
        assertEquals("[]", run("nodes").out().strip());
        Answer start = run("--node", "one", "start");
        assertEquals(1, start.exit());
        assertTrue(start.err().contains("no node called one"), start.err());
        assertFalse(Files.exists(folder.resolve("launchctl.calls")));
        assertFalse(JSON.readTree(run("--node", "one", "status").out()).get("initialised").asBoolean());
        assertEquals(2, run("dance").exit());
        assertEquals(2, run().exit());
        assertEquals(2, run("--node", "one", "create").exit());
        assertEquals(1, run("--node", "one", "create", "juggler").exit());
    }

    @Test
    void aNodeIsCreatedWithTheRolesNamedAndASecondCreationKeepsItsKeys() throws IOException {
        Answer created = run("--node", "one", "create", "scoring", "kernel");
        assertEquals(0, created.exit(), created.err());
        assertTrue(created.out().contains("scoring, kernel"), created.out());
        NodeHome home = root().node("one");
        NodeSettings first = NodeSettings.read(home.settings());
        assertEquals("one", first.node());
        assertEquals(2, first.stations().size());
        String card = run("--node", "one", "card").out();

        assertEquals(0, run("--node", "one", "create", "curator").exit());
        assertEquals(first, NodeSettings.read(home.settings()));
        assertEquals(card, run("--node", "one", "card").out());
        assertFalse(card.contains("private"));

        JsonNode nodes = JSON.readTree(run("nodes").out());
        assertEquals(1, nodes.size());
        assertEquals("one", nodes.get(0).get("node").asString());
        assertEquals(2, nodes.get(0).get("stations").size());
        assertFalse(nodes.get(0).get("inFleet").asBoolean());
    }

    @Test
    void twoNodesOfOneFleetPassAKourierBetweenThemUntilItWaitsForTheCurator() throws IOException {
        run("--node", "test-1", "create", "mail-adapter", "scoring");
        run("--node", "test-2", "create", "kernel", "curator");
        applyFleet("test-1", "test-2");
        assertTrue(JSON.readTree(run("--node", "test-1", "status").out()).get("inFleet").asBoolean());

        Answer launched = run("--node", "test-1", "launch-test", "approval");
        assertEquals(0, launched.exit(), launched.err());
        UUID kourier = UUID.fromString(launched.out().strip());
        // The node with no mail adapter launches nothing.
        assertEquals(1, run("--node", "test-2", "launch-test", "approval").exit());

        try (NodeService one = new NodeService(root().node("test-1"));
             NodeService two = new NodeService(root().node("test-2"))) {
            Instant now = Instant.now();
            for (int pass = 0; pass < 8; pass++) {
                PassReport first = one.pass(now.plusSeconds(60L * pass));
                PassReport second = two.pass(now.plusSeconds(60L * pass));
                assertEquals(List.of(), first.failures());
                assertEquals(List.of(), second.failures());
            }
            // The kernel's node holds the whole chain: launch, score, round close.
            JsonNode atKernel = JSON.readTree(run("--node", "test-2", "kouriers").out());
            assertEquals(1, atKernel.size());
            assertEquals(kourier.toString(), atKernel.get(0).get("kourier").asString());
            assertEquals("WAITING_FOR_CURATOR", atKernel.get(0).get("state").asString());
            assertEquals(3, atKernel.get(0).get("commits").asInt());
            assertEquals(TestAgent.APPROVAL.subject(), atKernel.get(0).get("subject").asString());

            JsonNode nodes = JSON.readTree(run("nodes").out());
            assertEquals(2, nodes.size());
            assertTrue(nodes.get(0).get("running").asBoolean());
            assertEquals(ProcessHandle.current().pid(), nodes.get(1).get("pid").asLong());

            Answer show = run("--node", "test-2", "show", kourier.toString());
            assertEquals(0, show.exit(), show.err());
            assertTrue(show.out().contains("test-1 scoring"), show.out());
            assertTrue(show.out().contains("test-2 kernel"), show.out());
            assertFalse(show.out().contains("An invented message"), "the dump shows no message content");
        }
        assertFalse(JSON.readTree(run("--node", "test-2", "status").out()).get("running").asBoolean());
    }

    @Test
    void aKourierWaitingForTheCuratorStaysWithTheCuratorItReachedWhenEveryNodeHasOne() throws IOException {
        // Without the hold, every copy went from curator to curator until set aside.
        // The field case of 2026-12-10: three nodes that each play every role passed a waiting
        // kourier from curator to curator until its hop budget set it aside.
        for (String name : List.of("node-a", "node-b", "node-c")) {
            run("--node", name, "create", "mail-adapter", "scoring", "kernel", "curator");
        }
        applyFleet("node-a", "node-b", "node-c");
        Answer launched = run("--node", "node-a", "launch-test", "approval");
        assertEquals(0, launched.exit(), launched.err());
        String kourier = launched.out().strip();

        try (NodeService a = new NodeService(root().node("node-a"));
             NodeService b = new NodeService(root().node("node-b"));
             NodeService c = new NodeService(root().node("node-c"))) {
            Instant now = Instant.now();
            Map<String, String> settled = new LinkedHashMap<>();
            for (int pass = 0; pass < 24; pass++) {
                for (NodeService service : List.of(a, b, c)) {
                    assertEquals(List.of(), service.pass(now.plusSeconds(60L * pass)).failures());
                }
                if (pass == 11) {
                    for (String name : List.of("node-a", "node-b", "node-c")) {
                        settled.put(name, run("--node", name, "kouriers").out());
                    }
                }
            }
            int waiting = 0;
            for (String name : List.of("node-a", "node-b", "node-c")) {
                String now24 = run("--node", name, "kouriers").out();
                assertEquals(settled.get(name), now24, name + " changed after the kourier came to rest");
                for (JsonNode row : JSON.readTree(now24)) {
                    if (!row.get("kourier").asString().equals(kourier)) {
                        continue;
                    }
                    assertFalse(row.get("state").asString().equals("SET_ASIDE"), name + ": " + row);
                    assertTrue(row.get("commits").asInt() < row.get("hopBudget").asInt(), name + ": " + row);
                    if (row.get("state").asString().equals("WAITING_FOR_CURATOR")) {
                        waiting++;
                        assertEquals(1, row.get("rounds").asInt(), name + ": " + row);
                    }
                }
            }
            // Each node's kernel closed its own first round, so each node's copy waits at its own
            // node's curator; a single curator for the fleet needs a single kernel per kourier.
            assertEquals(3, waiting, "each copy waits for the curator it reached, and stays");
        }
    }

    @Test
    void eachTestAgentIsLaunchedAndTheFailsafeAgentIsSetAsideAfterOneCommit() throws IOException {
        run("--node", "solo", "create", "mail-adapter", "scoring", "kernel", "curator");
        Map<String, TestAgent> launched = new LinkedHashMap<>();
        for (TestAgent agent : TestAgent.values()) {
            Answer answer = run("--node", "solo", "launch-test", agent.word());
            assertEquals(0, answer.exit(), answer.err());
            launched.put(answer.out().strip(), agent);
        }
        assertEquals(5, launched.size());
        try (NodeService service = new NodeService(root().node("solo"))) {
            Instant now = Instant.now();
            for (int pass = 0; pass < 6; pass++) {
                assertEquals(List.of(), service.pass(now.plusSeconds(60L * pass)).failures());
            }
            JsonNode rows = JSON.readTree(run("--node", "solo", "kouriers").out());
            assertEquals(5, rows.size());
            for (JsonNode row : rows) {
                TestAgent agent = launched.get(row.get("kourier").asString());
                assertEquals(agent.subject(), row.get("subject").asString());
                assertEquals(agent.sender(), row.get("sender").asString());
                if (agent == TestAgent.FAILSAFE) {
                    assertEquals("SET_ASIDE", row.get("state").asString());
                    assertEquals(2, row.get("commits").asInt());
                    assertEquals(1, row.get("hopBudget").asInt());
                } else {
                    // Version 0's rules bring every first round to the curator.
                    assertEquals("WAITING_FOR_CURATOR", row.get("state").asString(), agent.word());
                    assertEquals(3, row.get("commits").asInt());
                }
            }
            JsonNode status = JSON.readTree(run("--node", "solo", "status").out());
            assertEquals(4, status.get("outstanding").asInt());
            assertEquals(1, status.get("setAside").asInt());
        }
        Answer unknown = run("--node", "solo", "launch-test", "surprise");
        assertEquals(1, unknown.exit());
        assertTrue(unknown.err().contains("No test agent is called surprise"), unknown.err());
    }

    @Test
    void aFleetThatDoesNotListTheNodeOrGivesNoHostForAnotherMachineIsRefused() throws IOException {
        run("--node", "one", "create", "kernel");
        run("--node", "two", "create", "scoring");
        String cardTwo = run("--node", "two", "card").out();
        Answer notListed = runWith("{\"nodes\":[" + cardTwo + "]}", "--node", "one", "apply-fleet");
        assertEquals(1, notListed.exit());
        assertTrue(notListed.err().contains("does not list this node"), notListed.err());

        String cardOne = run("--node", "one", "card").out();
        ObjectNode elsewhere = (ObjectNode) JSON.readTree(cardTwo);
        elsewhere.put("machine", "Another-Machine");
        Answer noHost = runWith("{\"nodes\":[" + cardOne + "," + JSON.writeValueAsString(elsewhere) + "]}",
                "--node", "one", "apply-fleet");
        assertEquals(1, noHost.exit());
        assertTrue(noHost.err().contains("gives no host"), noHost.err());

        elsewhere.put("host", "other.example.org");
        Answer withHost = runWith("{\"nodes\":[" + cardOne + "," + JSON.writeValueAsString(elsewhere) + "]}",
                "--node", "one", "apply-fleet");
        assertEquals(0, withHost.exit(), withHost.err());
        assertEquals(1, runWith("not json", "--node", "one", "apply-fleet").exit());
    }

    @Test
    void startLoadsANodesOwnAgentAndStopUnloadsItAndARunningNodeIsNotRemoved() throws IOException {
        run("--node", "one", "create", "kernel");
        NodeHome home = root().node("one");
        LaunchAgent agent = agent(home);
        assertEquals(0, run("--node", "one", "start").exit());
        String plist = Files.readString(agent.file());
        assertTrue(plist.contains("<string>" + root().command() + "</string>"), plist);
        assertTrue(plist.contains("<string>--node</string>"));
        assertTrue(plist.contains("<string>one</string>"));
        assertTrue(plist.contains("<string>" + home.log() + "</string>"));
        assertTrue(agent.loaded());
        assertTrue(JSON.readTree(run("--node", "one", "status").out()).get("agentInstalled").asBoolean());

        Answer refused = run("--node", "one", "remove");
        assertEquals(1, refused.exit());
        assertTrue(refused.err().contains("Stop it before removing it"), refused.err());

        // Giving a loaded node a fleet starts it again.
        String card = run("--node", "one", "card").out();
        Answer applied = runWith("{\"nodes\":[" + card + "]}", "--node", "one", "apply-fleet");
        assertTrue(applied.out().contains("started again"), applied.out());

        assertEquals("Node one is stopped.", run("--node", "one", "stop").out().strip());
        assertFalse(Files.exists(agent.file()));
        assertEquals("Node one was not running.", run("--node", "one", "stop").out().strip());

        Answer removed = run("--node", "one", "remove");
        assertEquals(0, removed.exit(), removed.err());
        assertFalse(Files.exists(home.folder()));
        assertEquals("[]", run("nodes").out().strip());
    }

    @Test
    void launchdRefusingTheAgentIsAFailureWithItsWords() throws IOException {
        run("--node", "one", "create", "kernel");
        agent(root().node("one"));
        Path launchctl = folder.resolve("launchctl");
        Files.writeString(launchctl, """
                #!/bin/sh
                case "$1" in
                  print) exit 113 ;;
                  bootstrap) echo "Bootstrap failed: 5: Input/output error"; exit 5 ;;
                esac
                """);
        Files.setPosixFilePermissions(launchctl, PosixFilePermissions.fromString("rwx------"));
        Answer start = run("--node", "one", "start");
        assertEquals(1, start.exit());
        assertTrue(start.err().contains("Input/output error"), start.err());
    }
}
