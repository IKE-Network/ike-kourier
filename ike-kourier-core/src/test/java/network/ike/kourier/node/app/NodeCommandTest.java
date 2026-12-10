package network.ike.kourier.node.app;

import network.ike.kourier.runner.PassReport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The node's command against a node in a temporary folder, with a stand-in for
 * {@code launchctl} that records what it is asked.
 */
class NodeCommandTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @TempDir
    Path folder;

    /** What one run of the command answered. */
    private record Answer(int exit, String out, String err) {
    }

    private NodeHome home() {
        return new NodeHome(folder.resolve("home"));
    }

    private LaunchAgent agent() throws IOException {
        Path launchctl = folder.resolve("launchctl");
        if (!Files.exists(launchctl)) {
            // "print" succeeds only while the loaded marker exists; bootstrap makes it, bootout removes it.
            Files.writeString(launchctl, """
                    #!/bin/sh
                    echo "$@" >> "%s"
                    case "$1" in
                      print) test -f "%s" ;;
                      bootstrap) touch "%s" ;;
                      bootout) rm -f "%s" ;;
                    esac
                    """.formatted(folder.resolve("launchctl.calls"), folder.resolve("loaded"),
                    folder.resolve("loaded"), folder.resolve("loaded")));
            Files.setPosixFilePermissions(launchctl, PosixFilePermissions.fromString("rwx------"));
        }
        return new LaunchAgent("network.ike.kourier.test", folder.resolve("agents"), launchctl.toString(), 501L);
    }

    private Answer run(String... args) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int exit = NodeCommand.run(args, home(), agent(), new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
        return new Answer(exit, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    @Test
    void aHomeInTheSyncedFolderIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new NodeHome(Path.of("/Users/x/ike-dev/kourier")));
    }

    @Test
    void aNodeThatIsNotSetUpSaysSoAndHoldsNothing() throws IOException {
        Answer status = run("status");
        assertEquals(0, status.exit(), status.err());
        JsonNode json = JSON.readTree(status.out());
        assertFalse(json.get("initialised").asBoolean());
        assertFalse(json.get("running").asBoolean());
        assertFalse(json.get("agentInstalled").asBoolean());
        assertTrue(json.get("pid").isNull());
        assertEquals(0, json.get("kouriers").asInt());
        assertEquals("[]", run("kouriers").out().strip());

        Answer start = run("start");
        assertEquals(1, start.exit());
        assertTrue(start.err().contains("not set up"), start.err());
        assertFalse(Files.exists(folder.resolve("launchctl.calls")));
    }

    @Test
    void aSetUpMakesKeysSettingsAndARegistryAndASecondSetUpKeepsThem() throws IOException {
        assertEquals(0, run("init").exit());
        NodeHome home = home();
        assertTrue(home.initialised());
        NodeSettings first = NodeSettings.read(home.settings());
        assertEquals(4, first.stations().size());
        byte[] registry = Files.readAllBytes(home.registry());

        assertEquals(0, run("init").exit());
        assertEquals(first, NodeSettings.read(home.settings()));
        // The same keys are published again: only the publication time may differ.
        assertEquals(registry.length, Files.readAllBytes(home.registry()).length);

        JsonNode json = JSON.readTree(run("status").out());
        assertTrue(json.get("initialised").asBoolean());
        assertEquals(4, json.get("stations").size());
        assertEquals("Kernel station", json.get("stations").get(2).get("kind").asString());
    }

    @Test
    void anExampleKourierIsScoredAndBroughtToTheCuratorByTheRunningNode() throws IOException {
        run("init");
        Answer launched = run("launch-example");
        assertEquals(0, launched.exit(), launched.err());
        UUID kourier = UUID.fromString(launched.out().strip());

        // Not taken in yet: the node has not made a pass.
        assertEquals("[]", run("kouriers").out().strip());

        try (NodeService service = new NodeService(home())) {
            Instant now = Instant.now();
            for (int pass = 0; pass < 6; pass++) {
                PassReport report = service.pass(now.plusSeconds(60L * pass));
                assertEquals(java.util.List.of(), report.failures());
            }
            JsonNode status = JSON.readTree(run("status").out());
            assertTrue(status.get("running").asBoolean());
            assertEquals(ProcessHandle.current().pid(), status.get("pid").asLong());
            assertEquals(1, status.get("kouriers").asInt());
            assertEquals(1, status.get("outstanding").asInt());
            assertEquals(0, status.get("lastPassFailures").size());

            JsonNode rows = JSON.readTree(run("kouriers").out());
            assertEquals(1, rows.size());
            JsonNode row = rows.get(0);
            assertEquals(kourier.toString(), row.get("kourier").asString());
            assertEquals(TestAgent.APPROVAL.subject(), row.get("subject").asString());
            assertEquals("Dana Example <dana@example.org>", row.get("sender").asString());
            assertEquals("WAITING_FOR_CURATOR", row.get("state").asString());
            assertTrue(row.get("disposition").isNull());
            assertEquals(3, row.get("commits").asInt());
            assertEquals(16, row.get("hopBudget").asInt());
            assertEquals(1, row.get("rounds").asInt());

            Answer show = run("show", kourier.toString());
            assertEquals(0, show.exit(), show.err());
            assertTrue(show.out().contains("Round close"), show.out());
            assertFalse(show.out().contains("An invented message"), "the dump shows no message content");
        }
        // The node has stopped: its status file is gone.
        assertFalse(JSON.readTree(run("status").out()).get("running").asBoolean());
    }

    @Test
    void eachTestAgentIsLaunchedAndTheFailsafeAgentIsSetAsideAfterOneCommit() throws IOException {
        run("init");
        java.util.Map<String, TestAgent> launched = new java.util.LinkedHashMap<>();
        for (TestAgent agent : TestAgent.values()) {
            Answer answer = run("launch-test", agent.word());
            assertEquals(0, answer.exit(), answer.err());
            launched.put(answer.out().strip(), agent);
        }
        assertEquals(5, launched.size());
        try (NodeService service = new NodeService(home())) {
            Instant now = Instant.now();
            for (int pass = 0; pass < 6; pass++) {
                assertEquals(java.util.List.of(), service.pass(now.plusSeconds(60L * pass)).failures());
            }
            JsonNode rows = JSON.readTree(run("kouriers").out());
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
            JsonNode status = JSON.readTree(run("status").out());
            assertEquals(4, status.get("outstanding").asInt());
            assertEquals(1, status.get("setAside").asInt());
        }
    }

    @Test
    void aTestAgentThatDoesNotExistIsAFailure() throws IOException {
        run("init");
        Answer answer = run("launch-test", "surprise");
        assertEquals(1, answer.exit());
        assertTrue(answer.err().contains("No test agent is called surprise"), answer.err());
        assertEquals(2, run("launch-test").exit());
    }

    @Test
    void aKourierTheNodeDoesNotHoldAndACommandItDoesNotKnowAreFailures() throws IOException {
        run("init");
        Answer show = run("show", UUID.randomUUID().toString());
        assertEquals(1, show.exit());
        assertTrue(show.err().contains("holds no kourier"), show.err());
        assertEquals(1, run("show", "not-a-uuid").exit());
        assertEquals(2, run("dance").exit());
        assertEquals(2, run().exit());
    }

    @Test
    void startWritesTheAgentAndLoadsItAndStopUnloadsAndRemovesIt() throws IOException {
        run("init");
        LaunchAgent agent = agent();
        assertEquals(0, run("start").exit());
        String plist = Files.readString(agent.file());
        assertTrue(plist.contains("<string>" + home().command() + "</string>"), plist);
        assertTrue(plist.contains("<string>run</string>"));
        assertTrue(plist.contains("<string>" + home().log() + "</string>"));
        assertTrue(JSON.readTree(run("status").out()).get("agentInstalled").asBoolean());

        // A second start unloads the loaded agent first.
        assertEquals(0, run("start").exit());
        Answer stop = run("stop");
        assertEquals("The node is stopped.", stop.out().strip());
        assertFalse(Files.exists(agent.file()));
        assertEquals("The node was not running.", run("stop").out().strip());

        String domain = "gui/501";
        String target = domain + "/network.ike.kourier.test";
        assertEquals(String.join("\n",
                "print " + target, "bootstrap " + domain + " " + agent.file(),
                "print " + target, "bootout " + target, "print " + target,
                "bootstrap " + domain + " " + agent.file(),
                "print " + target, "bootout " + target, "print " + target,
                "print " + target) + "\n", Files.readString(folder.resolve("launchctl.calls")));
    }

    @Test
    void launchdRefusingTheAgentIsAFailureWithItsWords() throws IOException {
        run("init");
        Path launchctl = folder.resolve("launchctl");
        Files.writeString(launchctl, """
                #!/bin/sh
                case "$1" in
                  print) exit 113 ;;
                  bootstrap) echo "Bootstrap failed: 5: Input/output error"; exit 5 ;;
                esac
                """);
        Files.setPosixFilePermissions(launchctl, PosixFilePermissions.fromString("rwx------"));
        Answer start = run("start");
        assertEquals(1, start.exit());
        assertTrue(start.err().contains("Input/output error"), start.err());
    }
}
