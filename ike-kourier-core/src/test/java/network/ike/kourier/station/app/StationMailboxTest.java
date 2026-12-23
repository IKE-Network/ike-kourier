package network.ike.kourier.station.app;

import network.ike.kourier.mail.imap.ImapSettings;
import network.ike.kourier.runner.PassReport;
import network.ike.kourier.runner.PassReport.Failure;
import network.ike.kourier.runner.PassReport.Stage;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A station that reads a mailbox: the mail verbs of the station command and the running station,
 * against a real IMAP server inside the test, with a stand-in for the Keychain's command.
 */
class StationMailboxTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String SERVICE = StationMail.KEYCHAIN_SERVICE;
    private static final String[] ALL_ROLES = {"--station", "desk", "create", "mail-adapter", "scoring", "kernel",
            "curator"};

    @TempDir
    Path folder;

    private StandInKeychain keychain;

    /** What one run of the command answered. */
    private record Answer(int exit, String out, String err) {
    }

    @BeforeEach
    void makeTheKeychain() throws IOException {
        keychain = new StandInKeychain(folder);
    }

    private KourierRoot root() {
        return new KourierRoot(folder.resolve("root"));
    }

    /** A launchd agent whose {@code launchctl} is a stand-in that records what it is asked. */
    private LaunchAgent agent(StationHome home) {
        Path launchctl = folder.resolve("launchctl");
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
        return new LaunchAgent("network.ike.kourier.test." + home.name(), folder.resolve("agents"),
                launchctl.toString(), 501L);
    }

    private Answer run(String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int exit = StationCommand.run(args, root(), this::agent, keychain.program(),
                new ByteArrayInputStream(new byte[0]), new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
        return new Answer(exit, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    /** Sets a station to read the test's mail server, as a person does by changing the mail file. */
    private void pointAt(StationHome home, LocalMailServer mail, Instant since) {
        new StationMail(new ImapSettings(LocalMailServer.ACCOUNT, "127.0.0.1", mail.port(),
                ImapSettings.Security.NONE, LocalMailServer.USER, List.of("INBOX"), ""), since,
                StationMail.SCAN_INTERVAL, SERVICE).write(home.mail());
    }

    private JsonNode json(String... args) {
        Answer answer = run(args);
        assertEquals(0, answer.exit(), answer.err());
        return JSON.readTree(answer.out());
    }

    @Test
    void connectingWritesTheMailFileWithNoPasswordAndReadsNothing() throws IOException {
        assertEquals(0, run(ALL_ROLES).exit());
        StationHome home = root().station("desk");
        assertFalse(json("--station", "desk", "mail-status").get("connected").asBoolean());
        assertNull(json("--station", "desk", "status").get("mail"));

        Instant before = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Answer connected = run("--station", "desk", "mail-connect", "example-imap", "imap.example.net",
                "owner@example.net");
        assertEquals(0, connected.exit(), connected.err());
        assertTrue(connected.out().contains(
                "security add-generic-password -U -s 'network.ike.kourier.mail' -a 'owner@example.net' -w"),
                connected.out());
        assertTrue(connected.out().contains("Nothing is read yet."), connected.out());
        assertTrue(connected.out().contains("kourier --station desk mail-check"), connected.out());

        StationMail mail = StationMail.read(home.mail()).orElseThrow();
        assertEquals(new ImapSettings("example-imap", "imap.example.net", 993, ImapSettings.Security.TLS,
                "owner@example.net", List.of("INBOX"), ""), mail.imap());
        assertFalse(mail.since().isBefore(before), mail.since().toString());
        assertEquals(StationMail.SCAN_INTERVAL, mail.scanInterval());
        assertEquals(SERVICE, mail.keychainService());
        assertFalse(Files.exists(home.mailState()));

        JsonNode status = json("--station", "desk", "mail-status");
        assertTrue(status.get("connected").asBoolean());
        assertEquals("imap.example.net", status.get("host").asString());
        assertFalse(status.get("passwordInKeychain").asBoolean());
        assertTrue(status.get("scannedThrough").isNull());
        keychain.put(SERVICE, "owner@example.net", "invented");
        assertTrue(json("--station", "desk", "mail-status").get("passwordInKeychain").asBoolean());
        assertEquals("example-imap", json("--station", "desk", "status").get("mail").get("account").asString());

        Answer again = run("--station", "desk", "mail-connect", "other", "imap.example.org", "someone@example.org");
        assertEquals(1, again.exit());
        assertTrue(again.err().contains("already reads the mailbox example-imap"), again.err());
        assertEquals(2, run("--station", "desk", "mail-connect", "example-imap", "imap.example.net").exit());
    }

    @Test
    void theFoldersNamedAreTheOnesReadAndAStationWithNoMailAdapterReadsNoMailbox() {
        assertEquals(0, run(ALL_ROLES).exit());
        assertEquals(0, run("--station", "desk", "mail-connect", "example-imap", "imap.example.net",
                "owner@example.net", "INBOX", "Mailing lists").exit());
        assertEquals(List.of("INBOX", "Mailing lists"),
                StationMail.read(root().station("desk").mail()).orElseThrow().imap().folders());

        assertEquals(0, run("--station", "plain", "create", "scoring", "kernel").exit());
        Answer plain = run("--station", "plain", "mail-connect", "example-imap", "imap.example.net",
                "owner@example.net");
        assertEquals(1, plain.exit());
        assertTrue(plain.err().contains("has no mail adapter service"), plain.err());
        assertFalse(Files.exists(root().station("plain").mail()));
        Answer check = run("--station", "plain", "mail-check");
        assertEquals(1, check.exit());
        assertTrue(check.err().contains("reads no mailbox"), check.err());
    }

    @Test
    void theStationLaunchesAKourierForEachNewMessageOnceAndLeavesTheMailboxAsItWas() throws Exception {
        try (LocalMailServer mail = new LocalMailServer()) {
            assertEquals(0, run(ALL_ROLES).exit());
            StationHome home = root().station("desk");
            Instant now = Instant.now();
            pointAt(home, mail, now.minus(Duration.ofHours(1)));
            keychain.put(SERVICE, LocalMailServer.USER, mail.password());
            mail.deliver("Before the mailbox was connected", "early@example.org", now.minus(Duration.ofDays(2)));
            mail.deliver("Budget approval", "colleague@example.org", now.minus(Duration.ofMinutes(5)));
            List<String> flags = mail.inboxFlags();

            try (StationProgram program = new StationProgram(home, keychain.program())) {
                // The first pass scans: the message from before the since time is left alone.
                PassReport first = program.pass(now.plusSeconds(60));
                assertEquals(List.of(), first.failures());
                assertEquals(1, first.launched().size());
                assertEquals(1, json("--station", "desk", "kouriers").size());

                // A message that arrives is not read before the next scan is due.
                mail.deliver("Lunch on Friday", "friend@example.org", now.plusSeconds(90));
                for (int pass = 2; pass <= 5; pass++) {
                    PassReport between = program.pass(now.plusSeconds(60L * pass));
                    assertEquals(List.of(), between.failures());
                    assertEquals(List.of(), between.launched());
                }
                MailScan.State afterFirst = MailScan.State.read(home.mailState());
                assertEquals(Optional.of(now.plusSeconds(60)), afterFirst.scannedThrough());
                assertEquals(1, afterFirst.launched());

                // The second scan reads the first new message again, in its overlap, and launches it once.
                PassReport second = program.pass(now.plusSeconds(360));
                assertEquals(List.of(), second.failures());
                assertEquals(1, second.launched().size());
                assertEquals(2, json("--station", "desk", "kouriers").size());
                MailScan.State afterSecond = MailScan.State.read(home.mailState());
                assertEquals(Optional.of(now.plusSeconds(360)), afterSecond.scannedThrough());
                assertEquals(1, afterSecond.lastLaunched());
                assertEquals(2, afterSecond.launched());
                assertEquals("", afterSecond.lastFailure());

                for (int pass = 7; pass <= 10; pass++) {
                    assertEquals(List.of(), program.pass(now.plusSeconds(60L * pass)).failures());
                }
            }

            // Both went through scoring and the kernel and wait for the curator, who can read them.
            JsonNode waiting = json("--station", "desk", "curator-waiting").get("waiting");
            assertEquals(2, waiting.size(), waiting.toString());
            List<String> subjects = List.of(waiting.get(0).get("subject").asString(),
                    waiting.get(1).get("subject").asString());
            assertTrue(subjects.containsAll(List.of("Budget approval", "Lunch on Friday")), subjects.toString());
            for (JsonNode one : waiting) {
                assertTrue(one.get("text").asString().contains("The text of " + one.get("subject").asString()),
                        one.get("text").asString());
            }

            JsonNode status = json("--station", "desk", "status").get("mail");
            assertEquals(2, status.get("launched").asInt());
            assertEquals(now.plusSeconds(360).toString(), status.get("scannedThrough").asString());

            // Reading changed nothing: no message was marked read, and none was added, moved or removed.
            assertEquals(List.of("", ""), flags);
            assertEquals(List.of("", "", ""), mail.inboxFlags());
        }
    }

    @Test
    void aSignInThatFailsIsReportedWithoutThePasswordAndTriedAgainWhenTheNextScanIsDue() throws Exception {
        try (LocalMailServer mail = new LocalMailServer()) {
            assertEquals(0, run(ALL_ROLES).exit());
            StationHome home = root().station("desk");
            Instant now = Instant.now();
            pointAt(home, mail, now.minus(Duration.ofHours(1)));
            mail.deliver("Budget approval", "colleague@example.org", now.minus(Duration.ofMinutes(5)));

            try (StationProgram program = new StationProgram(home, keychain.program())) {
                // No password in the Keychain: the pass goes on, and says what is missing.
                PassReport none = program.pass(now.plusSeconds(60));
                assertEquals(1, none.failures().size(), none.failures().toString());
                Failure missing = none.failures().get(0);
                assertEquals(Stage.LAUNCH, missing.stage());
                assertTrue(missing.message().contains("The Keychain has no password for " + LocalMailServer.USER),
                        missing.message());

                // The mail server is not asked again at every pass.
                String wrong = "wrong-" + UUID.randomUUID();
                keychain.put(SERVICE, LocalMailServer.USER, wrong);
                assertEquals(List.of(), program.pass(now.plusSeconds(120)).failures());

                // A password the server refuses.
                PassReport refused = program.pass(now.plusSeconds(360));
                assertEquals(1, refused.failures().size(), refused.failures().toString());
                assertEquals(Stage.LAUNCH, refused.failures().get(0).stage());
                assertFalse(refused.failures().get(0).message().contains(wrong), refused.failures().get(0).message());
                MailScan.State failed = MailScan.State.read(home.mailState());
                assertTrue(failed.scannedThrough().isEmpty());
                assertEquals(Optional.of(now.plusSeconds(360)), failed.lastFailureAt());
                assertFalse(failed.lastFailure().isEmpty());
                assertFalse(Files.readString(home.mailState()).contains(wrong));
                JsonNode status = json("--station", "desk", "status").get("mail");
                assertEquals(now.plusSeconds(360).toString(), status.get("lastFailureAt").asString());
                assertFalse(status.toString().contains(wrong));
                assertEquals(0, json("--station", "desk", "kouriers").size());

                // The right password: the next scan reads from the since time and launches.
                keychain.put(SERVICE, LocalMailServer.USER, mail.password());
                PassReport read = program.pass(now.plusSeconds(660));
                assertEquals(List.of(), read.failures());
                assertEquals(1, read.launched().size());
                MailScan.State recovered = MailScan.State.read(home.mailState());
                assertEquals(Optional.of(now.plusSeconds(660)), recovered.scannedThrough());
                assertTrue(recovered.lastFailureAt().isEmpty());
                assertEquals("", recovered.lastFailure());
            }
        }
    }

    @Test
    void aStationThatHasStartedReadsAsRunningWhileItsFirstPassIsUnderWay() throws Exception {
        try (LocalMailServer mail = new LocalMailServer()) {
            assertEquals(0, run(ALL_ROLES).exit());
            StationHome home = root().station("desk");
            pointAt(home, mail, Instant.now().minus(Duration.ofHours(1)));
            // The Keychain takes three seconds to answer, so the first pass takes that long.
            keychain.slow(SERVICE, LocalMailServer.USER);

            try (StationProgram program = new StationProgram(home, keychain.program())) {
                program.start(report -> {
                });
                JsonNode starting = json("--station", "desk", "status");
                assertTrue(starting.get("running").asBoolean(), starting.toString());
                assertTrue(starting.get("lastPassAt").isNull(), starting.toString());
                assertEquals(0, starting.get("lastPassFailures").size());

                // When the pass ends, its time and its failure are there to read.
                JsonNode passed = starting;
                for (int tries = 0; tries < 100 && passed.get("lastPassAt").isNull(); tries++) {
                    Thread.sleep(100);
                    passed = json("--station", "desk", "status");
                }
                assertTrue(passed.get("running").asBoolean(), passed.toString());
                assertFalse(passed.get("lastPassAt").isNull(), passed.toString());
                assertEquals(1, passed.get("lastPassFailures").size(), passed.toString());
                assertTrue(passed.get("lastPassFailures").get(0).asString().startsWith("LAUNCH: "),
                        passed.toString());
            }
            assertFalse(json("--station", "desk", "status").get("running").asBoolean());
        }
    }

    @Test
    void aCheckSignsInAndCountsAndLaunchesNothing() throws Exception {
        try (LocalMailServer mail = new LocalMailServer()) {
            assertEquals(0, run(ALL_ROLES).exit());
            StationHome home = root().station("desk");
            Instant now = Instant.now();
            pointAt(home, mail, now.minus(Duration.ofHours(1)));
            keychain.put(SERVICE, LocalMailServer.USER, mail.password());
            mail.deliver("Budget approval", "colleague@example.org", now.minus(Duration.ofMinutes(5)));
            mail.deliver("Lunch on Friday", "friend@example.org", now.minus(Duration.ofHours(3)));

            Answer checked = run("--station", "desk", "mail-check");
            assertEquals(0, checked.exit(), checked.err());
            assertTrue(checked.out().contains("Signed in to 127.0.0.1 as " + LocalMailServer.USER + "."),
                    checked.out());
            assertTrue(checked.out().contains("INBOX: 2 messages, "), checked.out());
            assertTrue(checked.out().contains("Messages in the sample: 2"), checked.out());
            assertTrue(checked.out().contains("the time from which the station launches kouriers: 1."),
                    checked.out());
            assertTrue(checked.out().contains("Nothing was launched"), checked.out());
            // Counts only: nothing of a message is shown.
            for (String shown : List.of("Budget", "Lunch", "colleague", "friend", "The text of")) {
                assertFalse(checked.out().contains(shown), checked.out());
            }
            assertEquals(0, json("--station", "desk", "kouriers").size());
            assertFalse(Files.exists(home.mailState()));
            assertEquals(List.of("", ""), mail.inboxFlags());

            assertEquals(1, run("--station", "desk", "mail-check", "99").exit());
            Answer word = run("--station", "desk", "mail-check", "soon");
            assertEquals(1, word.exit());
            assertTrue(word.err().contains("takes a number of days"), word.err());
            assertEquals(2, run("--station", "desk", "mail-check", "1", "2").exit());

            String wrong = "wrong-" + UUID.randomUUID();
            keychain.put(SERVICE, LocalMailServer.USER, wrong);
            Answer refused = run("--station", "desk", "mail-check");
            assertEquals(1, refused.exit());
            assertFalse(refused.err().isBlank());
            assertFalse(refused.err().contains(wrong), refused.err());
            assertFalse(refused.out().contains("Signed in"), refused.out());
        }
    }

    @Test
    void disconnectingRemovesTheMailFilesAndStartsARunningStationAgain() throws IOException {
        assertEquals(0, run(ALL_ROLES).exit());
        StationHome home = root().station("desk");
        assertEquals(0, run("--station", "desk", "mail-connect", "example-imap", "imap.example.net",
                "owner@example.net").exit());
        Files.writeString(home.mailState(), "scanned.through=2026-12-01T00:00:00Z\n");
        assertEquals(0, run("--station", "desk", "start").exit());

        Answer gone = run("--station", "desk", "mail-disconnect");
        assertEquals(0, gone.exit(), gone.err());
        assertTrue(gone.out().contains("no longer reads the mailbox example-imap"), gone.out());
        assertTrue(gone.out().contains(
                "security delete-generic-password -s 'network.ike.kourier.mail' -a 'owner@example.net'"), gone.out());
        assertTrue(gone.out().contains("The station was started again."), gone.out());
        assertFalse(Files.exists(home.mail()));
        assertFalse(Files.exists(home.mailState()));
        long starts = Files.readAllLines(folder.resolve("launchctl.calls")).stream()
                .filter(call -> call.startsWith("bootstrap ")).count();
        assertEquals(2, starts);
        assertNull(json("--station", "desk", "status").get("mail"));

        Answer twice = run("--station", "desk", "mail-disconnect");
        assertEquals(1, twice.exit());
        assertTrue(twice.err().contains("reads no mailbox"), twice.err());
    }
}
