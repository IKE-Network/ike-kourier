package network.ike.kourier.station.app;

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
 * The station command against stations in a temporary folder, with a stand-in for {@code launchctl}
 * that records what it is asked.
 */
class StationCommandTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @TempDir
    Path folder;

    /** What one run of the command answered. */
    private record Answer(int exit, String out, String err) {
    }

    private KourierRoot root() {
        return new KourierRoot(folder.resolve("root"));
    }

    private LaunchAgent agent(StationHome home) {
        Path launchctl = folder.resolve("launchctl");
        Path loaded = folder.resolve("loaded-" + home.name());
        try {
            if (!Files.exists(launchctl)) {
                // "print" succeeds only while the station's loaded marker exists.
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
        int exit = StationCommand.run(args, root(), this::agent,
                new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)),
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
        return new Answer(exit, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    /** Collects the cards of some stations into a fleet configuration and gives it to each. */
    private void applyFleet(String... stations) throws IOException {
        ObjectNode fleet = JSON.createObjectNode();
        ArrayNode list = fleet.putArray("stations");
        for (String station : stations) {
            Answer card = run("--station", station, "card");
            assertEquals(0, card.exit(), card.err());
            list.add(JSON.readTree(card.out()));
        }
        for (String station : stations) {
            Answer applied = runWith(JSON.writeValueAsString(fleet), "--station", station, "apply-fleet");
            assertEquals(0, applied.exit(), applied.err());
        }
    }

    @Test
    void aStationsHomeInTheSyncedFolderIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new StationHome(Path.of("/Users/x/ike-dev/kourier")));
        assertThrows(IllegalArgumentException.class, () -> root().station("Not A Name"));
        assertThrows(IllegalArgumentException.class, () -> root().station("../escape"));
    }

    @Test
    void aMachineWithNoStationsListsNoneAndAStationThatDoesNotExistIsAFailure() throws IOException {
        assertEquals("[]", run("stations").out().strip());
        Answer start = run("--station", "one", "start");
        assertEquals(1, start.exit());
        assertTrue(start.err().contains("no station called one"), start.err());
        assertFalse(Files.exists(folder.resolve("launchctl.calls")));
        assertFalse(JSON.readTree(run("--station", "one", "status").out()).get("initialised").asBoolean());
        assertEquals(2, run("dance").exit());
        assertEquals(2, run().exit());
        assertEquals(2, run("--station", "one", "create").exit());
        assertEquals(1, run("--station", "one", "create", "juggler").exit());
    }

    @Test
    void aStationIsCreatedWithTheRolesNamedAndASecondCreationKeepsItsKeys() throws IOException {
        Answer created = run("--station", "one", "create", "scoring", "kernel");
        assertEquals(0, created.exit(), created.err());
        assertTrue(created.out().contains("scoring, kernel"), created.out());
        StationHome home = root().station("one");
        StationSettings first = StationSettings.read(home.settings());
        assertEquals("one", first.station());
        assertEquals(2, first.services().size());
        String card = run("--station", "one", "card").out();

        assertEquals(0, run("--station", "one", "create", "curator").exit());
        assertEquals(first, StationSettings.read(home.settings()));
        assertEquals(card, run("--station", "one", "card").out());
        assertFalse(card.contains("private"));

        JsonNode stations = JSON.readTree(run("stations").out());
        assertEquals(1, stations.size());
        assertEquals("one", stations.get(0).get("station").asString());
        assertEquals(2, stations.get(0).get("services").size());
        assertFalse(stations.get(0).get("inFleet").asBoolean());
    }

    @Test
    void twoStationsOfOneFleetPassAKourierBetweenThemUntilItWaitsForTheCurator() throws IOException {
        run("--station", "test-1", "create", "mail-adapter", "scoring");
        run("--station", "test-2", "create", "kernel", "curator");
        applyFleet("test-1", "test-2");
        assertTrue(JSON.readTree(run("--station", "test-1", "status").out()).get("inFleet").asBoolean());

        Answer launched = run("--station", "test-1", "launch-test", "approval");
        assertEquals(0, launched.exit(), launched.err());
        UUID kourier = UUID.fromString(launched.out().strip());
        // The station with no mail adapter launches nothing.
        assertEquals(1, run("--station", "test-2", "launch-test", "approval").exit());

        try (StationProgram one = new StationProgram(root().station("test-1"));
             StationProgram two = new StationProgram(root().station("test-2"))) {
            Instant now = Instant.now();
            for (int pass = 0; pass < 8; pass++) {
                PassReport first = one.pass(now.plusSeconds(60L * pass));
                PassReport second = two.pass(now.plusSeconds(60L * pass));
                assertEquals(List.of(), first.failures());
                assertEquals(List.of(), second.failures());
            }
            // The kernel's station holds the whole chain: launch, score, round close.
            JsonNode atKernel = JSON.readTree(run("--station", "test-2", "kouriers").out());
            assertEquals(1, atKernel.size());
            assertEquals(kourier.toString(), atKernel.get(0).get("kourier").asString());
            assertEquals("WAITING_FOR_CURATOR", atKernel.get(0).get("state").asString());
            assertEquals(3, atKernel.get(0).get("commits").asInt());
            assertEquals(TestAgent.APPROVAL.subject(), atKernel.get(0).get("subject").asString());

            JsonNode stations = JSON.readTree(run("stations").out());
            assertEquals(2, stations.size());
            assertTrue(stations.get(0).get("running").asBoolean());
            assertEquals(ProcessHandle.current().pid(), stations.get(1).get("pid").asLong());

            Answer show = run("--station", "test-2", "show", kourier.toString());
            assertEquals(0, show.exit(), show.err());
            assertTrue(show.out().contains("test-1 scoring"), show.out());
            assertTrue(show.out().contains("test-2 kernel"), show.out());
            assertFalse(show.out().contains("An invented message"), "the dump shows no message content");
        }
        assertFalse(JSON.readTree(run("--station", "test-2", "status").out()).get("running").asBoolean());
    }

    @Test
    void aKourierWaitingForTheCuratorStaysWithTheCuratorItReachedWhenEveryStationHasOne() throws IOException {
        // Without the hold, every copy went from curator to curator until set aside.
        // The field case of 2026-12-10: three stations that each play every role passed a waiting
        // kourier from curator to curator until its hop budget set it aside.
        for (String name : List.of("station-a", "station-b", "station-c")) {
            run("--station", name, "create", "mail-adapter", "scoring", "kernel", "curator");
        }
        applyFleet("station-a", "station-b", "station-c");
        Answer launched = run("--station", "station-a", "launch-test", "approval");
        assertEquals(0, launched.exit(), launched.err());
        String kourier = launched.out().strip();

        try (StationProgram a = new StationProgram(root().station("station-a"));
             StationProgram b = new StationProgram(root().station("station-b"));
             StationProgram c = new StationProgram(root().station("station-c"))) {
            Instant now = Instant.now();
            Map<String, String> settled = new LinkedHashMap<>();
            for (int pass = 0; pass < 24; pass++) {
                for (StationProgram program : List.of(a, b, c)) {
                    assertEquals(List.of(), program.pass(now.plusSeconds(60L * pass)).failures());
                }
                if (pass == 11) {
                    for (String name : List.of("station-a", "station-b", "station-c")) {
                        settled.put(name, run("--station", name, "kouriers").out());
                    }
                }
            }
            int waiting = 0;
            for (String name : List.of("station-a", "station-b", "station-c")) {
                String now24 = run("--station", name, "kouriers").out();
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
            // Each station's kernel closed its own first round, so each station's copy waits at its own
            // station's curator; a single curator for the fleet needs a single kernel per kourier.
            assertEquals(3, waiting, "each copy waits for the curator it reached, and stays");
        }
    }

    @Test
    void aStationDeliversWithTheFleetKeyAndNeverThroughAnAgent() throws IOException {
        Path home = Files.createDirectories(folder.resolve("user"));
        assertEquals(List.of("-o", "IdentityAgent=none", "-o", "ConnectTimeout=10"),
                StationProgram.fleetKeyOptions(home));

        Path key = Files.createDirectories(home.resolve(".ssh")).resolve("id_ed25519_fleet");
        Files.writeString(key, "an invented key");
        assertEquals(List.of("-i", key.toString(), "-o", "IdentitiesOnly=yes", "-o", "IdentityAgent=none",
                "-o", "ConnectTimeout=10"), StationProgram.fleetKeyOptions(home));
    }

    @Test
    void eachTestAgentIsLaunchedAndTheFailsafeAgentIsSetAsideAfterOneCommit() throws IOException {
        run("--station", "solo", "create", "mail-adapter", "scoring", "kernel", "curator");
        Map<String, TestAgent> launched = new LinkedHashMap<>();
        for (TestAgent agent : TestAgent.values()) {
            Answer answer = run("--station", "solo", "launch-test", agent.word());
            assertEquals(0, answer.exit(), answer.err());
            launched.put(answer.out().strip(), agent);
        }
        assertEquals(5, launched.size());
        try (StationProgram program = new StationProgram(root().station("solo"))) {
            Instant now = Instant.now();
            for (int pass = 0; pass < 6; pass++) {
                assertEquals(List.of(), program.pass(now.plusSeconds(60L * pass)).failures());
            }
            JsonNode rows = JSON.readTree(run("--station", "solo", "kouriers").out());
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
            JsonNode status = JSON.readTree(run("--station", "solo", "status").out());
            assertEquals(4, status.get("outstanding").asInt());
            assertEquals(1, status.get("setAside").asInt());
        }
        Answer unknown = run("--station", "solo", "launch-test", "surprise");
        assertEquals(1, unknown.exit());
        assertTrue(unknown.err().contains("No test agent is called surprise"), unknown.err());
    }

    @Test
    void aFleetThatDoesNotListTheStationOrGivesNoHostForAnotherMachineIsRefused() throws IOException {
        run("--station", "one", "create", "kernel");
        run("--station", "two", "create", "scoring");
        String cardTwo = run("--station", "two", "card").out();
        Answer notListed = runWith("{\"stations\":[" + cardTwo + "]}", "--station", "one", "apply-fleet");
        assertEquals(1, notListed.exit());
        assertTrue(notListed.err().contains("does not list this station"), notListed.err());

        String cardOne = run("--station", "one", "card").out();
        ObjectNode elsewhere = (ObjectNode) JSON.readTree(cardTwo);
        elsewhere.put("machine", "Another-Machine");
        Answer noHost = runWith("{\"stations\":[" + cardOne + "," + JSON.writeValueAsString(elsewhere) + "]}",
                "--station", "one", "apply-fleet");
        assertEquals(1, noHost.exit());
        assertTrue(noHost.err().contains("gives no host"), noHost.err());

        elsewhere.put("host", "other.example.org");
        Answer withHost = runWith("{\"stations\":[" + cardOne + "," + JSON.writeValueAsString(elsewhere) + "]}",
                "--station", "one", "apply-fleet");
        assertEquals(0, withHost.exit(), withHost.err());
        assertEquals(1, runWith("not json", "--station", "one", "apply-fleet").exit());
    }

    @Test
    void startLoadsAStationsOwnAgentAndStopUnloadsItAndARunningStationIsNotRemoved() throws IOException {
        run("--station", "one", "create", "kernel");
        StationHome home = root().station("one");
        LaunchAgent agent = agent(home);
        assertEquals(0, run("--station", "one", "start").exit());
        String plist = Files.readString(agent.file());
        assertTrue(plist.contains("<string>" + root().command() + "</string>"), plist);
        assertTrue(plist.contains("<string>--station</string>"));
        assertTrue(plist.contains("<string>one</string>"));
        assertTrue(plist.contains("<string>" + home.log() + "</string>"));
        assertTrue(agent.loaded());
        assertTrue(JSON.readTree(run("--station", "one", "status").out()).get("agentInstalled").asBoolean());

        Answer refused = run("--station", "one", "remove");
        assertEquals(1, refused.exit());
        assertTrue(refused.err().contains("Stop it before removing it"), refused.err());

        // Giving a loaded station a fleet starts it again.
        String card = run("--station", "one", "card").out();
        Answer applied = runWith("{\"stations\":[" + card + "]}", "--station", "one", "apply-fleet");
        assertTrue(applied.out().contains("started again"), applied.out());

        assertEquals("Station one is stopped.", run("--station", "one", "stop").out().strip());
        assertFalse(Files.exists(agent.file()));
        assertEquals("Station one was not running.", run("--station", "one", "stop").out().strip());

        Answer removed = run("--station", "one", "remove");
        assertEquals(0, removed.exit(), removed.err());
        assertFalse(Files.exists(home.folder()));
        assertEquals("[]", run("stations").out().strip());
    }

    @Test
    void launchdRefusingTheAgentIsAFailureWithItsWords() throws IOException {
        run("--station", "one", "create", "kernel");
        agent(root().station("one"));
        Path launchctl = folder.resolve("launchctl");
        Files.writeString(launchctl, """
                #!/bin/sh
                case "$1" in
                  print) exit 113 ;;
                  bootstrap) echo "Bootstrap failed: 5: Input/output error"; exit 5 ;;
                esac
                """);
        Files.setPosixFilePermissions(launchctl, PosixFilePermissions.fromString("rwx------"));
        Answer start = run("--station", "one", "start");
        assertEquals(1, start.exit());
        assertTrue(start.err().contains("Input/output error"), start.err());
    }
}
