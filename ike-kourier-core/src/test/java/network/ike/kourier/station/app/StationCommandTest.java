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

    /** Creates a station with every service, launches one test kourier and runs it to the curator. */
    private String waitingKourier(StationProgram program, String station, TestAgent agent, Instant now) {
        Answer launched = run("--station", station, "launch-test", agent.word());
        assertEquals(0, launched.exit(), launched.err());
        for (int pass = 0; pass < 6; pass++) {
            assertEquals(List.of(), program.pass(now.plusSeconds(60L * pass)).failures());
        }
        return launched.out().strip();
    }

    private JsonNode row(String station, String kourier) {
        for (JsonNode row : JSON.readTree(run("--station", station, "kouriers").out())) {
            if (row.get("kourier").asString().equals(kourier)) {
                return row;
            }
        }
        throw new AssertionError("Station " + station + " holds no kourier " + kourier);
    }

    private void passes(StationProgram program, Instant from, int count) {
        for (int pass = 0; pass < count; pass++) {
            assertEquals(List.of(), program.pass(from.plusSeconds(60L * pass)).failures());
        }
    }

    @Test
    void theCuratorSeesTheWaitingMessageAndAcceptingARecommendationSettlesIt() throws IOException {
        run("--station", "desk", "create", "mail-adapter", "scoring", "kernel", "curator");
        try (StationProgram program = new StationProgram(root().station("desk"))) {
            Instant now = Instant.now();
            String kourier = waitingKourier(program, "desk", TestAgent.APPROVAL, now);

            Answer waiting = run("--station", "desk", "curator-waiting");
            assertEquals(0, waiting.exit(), waiting.err());
            JsonNode desk = JSON.readTree(waiting.out());
            assertEquals("desk", desk.get("station").asString());
            assertEquals(7, desk.get("dispositions").size());
            assertEquals(1, desk.get("waiting").size());
            JsonNode one = desk.get("waiting").get(0);
            assertEquals(kourier, one.get("kourier").asString());
            assertEquals(TestAgent.APPROVAL.subject(), one.get("subject").asString());
            assertEquals(TestAgent.APPROVAL.sender(), one.get("sender").asString());
            // The message was opened with the curator's key: its text is there to read.
            assertTrue(one.get("text").asString().contains(TestAgent.APPROVAL.subject()), one.get("text").asString());
            // And it is given as a person reads it: headers decoded, the body as blocks.
            JsonNode message = one.get("message");
            assertEquals(TestAgent.APPROVAL.subject(), message.get("subject").asString());
            assertEquals("Dana Example", message.get("from").get(0).get("name").asString());
            assertEquals("dana@example.org", message.get("from").get(0).get("address").asString());
            assertEquals("owner@example.net", message.get("to").get(0).get("address").asString());
            assertTrue(message.get("sent").isString(), message.toString());
            assertEquals(0, message.get("attachments").size());
            assertEquals(0, message.get("pictures").size());
            assertEquals(0, message.get("trackers").asInt());
            assertFalse(message.get("formatted").get("truncated").asBoolean());
            assertEquals(1, message.get("formatted").get("blocks").size());
            // A value that says nothing is left out, and a message of one form has no second form.
            assertEquals("{\"kind\":\"paragraph\",\"runs\":[{\"text\":\"An invented message, written by the kourier "
                    + "station to try itself out.\"}]}", message.get("formatted").get("blocks").get(0).toString());
            assertFalse(message.has("plain"));
            assertEquals(1, one.get("round").asInt());
            assertEquals(1, one.get("suggestions").size());
            JsonNode suggestion = one.get("suggestions").get(0);
            assertEquals("desk scoring", suggestion.get("serviceName").asString());
            assertFalse(suggestion.get("byCurator").asBoolean());
            assertTrue(suggestion.get("probability").isNumber(), suggestion.toString());

            Answer decided = run("--station", "desk", "curator-decide", kourier, "accept",
                    suggestion.get("recommendation").asString());
            assertEquals(0, decided.exit(), decided.err());
            assertTrue(decided.out().contains("was delivered to station desk"), decided.out());

            passes(program, now.plusSeconds(600), 4);
            JsonNode settled = row("desk", kourier);
            assertEquals("SETTLED", settled.get("state").asString(), settled.toString());
            assertEquals(suggestion.get("dispositionName").asString(), settled.get("disposition").asString());
            assertEquals(0, JSON.readTree(run("--station", "desk", "curator-waiting").out()).get("waiting").size());
        }
    }

    @Test
    void dismissingClosesTheThreadUnsettled() throws IOException {
        run("--station", "desk", "create", "mail-adapter", "scoring", "kernel", "curator");
        try (StationProgram program = new StationProgram(root().station("desk"))) {
            Instant now = Instant.now();
            String kourier = waitingKourier(program, "desk", TestAgent.JUNK, now);

            Answer decided = run("--station", "desk", "curator-decide", kourier, "dismiss");
            assertEquals(0, decided.exit(), decided.err());
            passes(program, now.plusSeconds(600), 4);
            assertEquals("CLOSED_UNSETTLED", row("desk", kourier).get("state").asString());
        }
    }

    @Test
    void aDesignedMessageIsGivenAsBlocksInBothItsFormsWithNothingOfItsPage() throws IOException {
        run("--station", "desk", "create", "mail-adapter", "scoring", "kernel", "curator");
        try (StationProgram program = new StationProgram(root().station("desk"))) {
            waitingKourier(program, "desk", TestAgent.INFORMATION, Instant.now());

            String answer = run("--station", "desk", "curator-waiting").out();
            JsonNode message = JSON.readTree(answer).get("waiting").get(0).get("message");
            assertEquals("minutes.example.org", message.get("mailingList").asString());
            // The logo is carried inside the message, the chart is on a server, and the pixel is tracking.
            assertEquals("[{\"id\":\"p1\",\"source\":\"inside\",\"width\":140,\"height\":40},"
                    + "{\"id\":\"p2\",\"source\":\"remote\",\"width\":320,\"height\":120}]",
                    message.get("pictures").toString());
            assertEquals(1, message.get("trackers").asInt());
            // No address of a picture is given to the view: it has nothing to ask a server with.
            assertFalse(answer.contains("attendance.png"), answer);
            assertFalse(answer.contains("open.gif"), answer);
            JsonNode blocks = message.get("formatted").get("blocks");
            assertEquals("{\"kind\":\"heading\",\"level\":1,\"runs\":[{\"text\":\"Minutes of Tuesday's meeting\"}]}",
                    blocks.get(1).toString());
            assertEquals("{\"kind\":\"item\",\"marker\":\"1.\",\"indent\":1,\"runs\":[{\"text\":\"The budget is "
                    + "accepted as proposed.\"}]}", blocks.get(4).toString());
            assertEquals("{\"text\":\"the shared folder\",\"link\":\"https://minutes.example.org/meetings/2026/12/22/"
                    + "papers?list=minutes&message=0123456789abcdef0123456789abcdef\"}",
                    blocks.get(11).get("runs").get(1).toString());
            // A picture has its place in the text, with its description and its name and no address.
            assertEquals("{\"kind\":\"paragraph\",\"runs\":[{\"text\":\"Attendance this year\",\"picture\":true,"
                    + "\"image\":\"p2\"}]}", blocks.get(10).toString());
            assertEquals(1, blocks.get(13).get("quote").asInt());
            assertEquals("{\"kind\":\"rule\"}", blocks.get(14).toString());
            // The plain form is there too, and no markup of the page, no picture and no script comes
            // with either.
            assertTrue(message.get("plain").get("blocks").size() > 4, message.get("plain").toString());
            assertFalse(message.toString().contains("<"), message.toString());
            assertFalse(message.toString().contains("open.gif"), message.toString());
            assertFalse(message.toString().contains("logo.png"), message.toString());
        }
    }

    @Test
    void choosingADispositionComesBackFirstAndAcceptingItSettlesOnIt() throws IOException {
        run("--station", "desk", "create", "mail-adapter", "scoring", "kernel", "curator");
        try (StationProgram program = new StationProgram(root().station("desk"))) {
            Instant now = Instant.now();
            String kourier = waitingKourier(program, "desk", TestAgent.INFORMATION, now);

            Answer chose = run("--station", "desk", "curator-decide", kourier, "choose", "delegate-mail");
            assertEquals(0, chose.exit(), chose.err());
            passes(program, now.plusSeconds(600), 4);

            JsonNode back = JSON.readTree(run("--station", "desk", "curator-waiting").out()).get("waiting").get(0);
            assertEquals(2, back.get("round").asInt());
            JsonNode mine = back.get("suggestions").get(0);
            assertTrue(mine.get("byCurator").asBoolean(), back.toString());
            assertEquals("delegate-mail", mine.get("disposition").asString());

            Answer accepted = run("--station", "desk", "curator-decide", kourier, "accept",
                    mine.get("recommendation").asString());
            assertEquals(0, accepted.exit(), accepted.err());
            passes(program, now.plusSeconds(1200), 4);
            JsonNode settled = row("desk", kourier);
            assertEquals("SETTLED", settled.get("state").asString(), settled.toString());
            assertEquals("Delegate mail", settled.get("disposition").asString());
        }
    }

    @Test
    void askingAgainNeedsAReasonAndSendsTheKourierToAnotherRound() throws IOException {
        run("--station", "desk", "create", "mail-adapter", "scoring", "kernel", "curator");
        try (StationProgram program = new StationProgram(root().station("desk"))) {
            Instant now = Instant.now();
            String kourier = waitingKourier(program, "desk", TestAgent.CRITICAL, now);
            String recommendation = JSON.readTree(run("--station", "desk", "curator-waiting").out())
                    .get("waiting").get(0).get("suggestions").get(0).get("recommendation").asString();

            Answer silent = run("--station", "desk", "curator-decide", kourier, "ask-again", recommendation);
            assertEquals(1, silent.exit());
            assertTrue(silent.err().contains("needs a reason"), silent.err());

            Answer asked = runWith("This one is from my department chair.", "--station", "desk", "curator-decide",
                    kourier, "ask-again", recommendation);
            assertEquals(0, asked.exit(), asked.err());
            passes(program, now.plusSeconds(600), 6);
            JsonNode row = row("desk", kourier);
            assertTrue(row.get("rounds").asInt() >= 2, row.toString());
        }
    }

    @Test
    void aDecisionOnWhatDoesNotStandOrIsNotWaitingIsRefused() throws IOException {
        run("--station", "desk", "create", "mail-adapter", "scoring", "kernel", "curator");
        try (StationProgram program = new StationProgram(root().station("desk"))) {
            String kourier = waitingKourier(program, "desk", TestAgent.APPROVAL, Instant.now());

            Answer stranger = run("--station", "desk", "curator-decide", kourier, "accept", UUID.randomUUID().toString());
            assertEquals(1, stranger.exit());
            assertTrue(stranger.err().contains("stands on the kourier"), stranger.err());

            Answer unknown = run("--station", "desk", "curator-decide", kourier, "choose", "frame-it");
            assertEquals(1, unknown.exit());
            assertTrue(unknown.err().contains("No disposition a person may choose is called frame-it"), unknown.err());

            Answer absent = run("--station", "desk", "curator-decide", UUID.randomUUID().toString(), "dismiss");
            assertEquals(1, absent.exit());
            assertTrue(absent.err().contains("holds no kourier"), absent.err());
        }
        run("--station", "plain", "create", "scoring");
        Answer noCurator = run("--station", "plain", "curator-waiting");
        assertEquals(1, noCurator.exit());
        assertTrue(noCurator.err().contains("has no curator service"), noCurator.err());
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
