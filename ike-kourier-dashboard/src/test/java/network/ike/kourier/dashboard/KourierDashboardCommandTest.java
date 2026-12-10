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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The headless command against stand-in programs: what each command prints and what it exits with.
 */
class KourierDashboardCommandTest {

    private static final Machine LOCAL = new Machine("this-mac", true);
    private static final Machine STUDIO = new Machine("kec-studio.local", false);
    private static final ZoneId ZONE = ZoneId.of("America/Los_Angeles");

    @TempDir
    Path work;

    private StandIns standIns;
    private Fleet fleet;
    private NodeClient client;
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    @BeforeEach
    void writeTheStandIns() throws IOException {
        standIns = new StandIns(work);
        client = new NodeClient(standIns.access());
        Path peers = Files.writeString(work.resolve("peers.conf"), "kec-studio.local\nthis-mac.local\ngraphlet.local\n");
        fleet = new Fleet(peers, () -> "this-mac");
    }

    private int run(String... args) {
        out.reset();
        err.reset();
        return KourierDashboardCommand.run(args, new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8), fleet, client, ZONE);
    }

    private String out() {
        return out.toString(StandardCharsets.UTF_8);
    }

    private String err() {
        return err.toString(StandardCharsets.UTF_8);
    }

    @Test
    void fleetPrintsOneLineForEachMachineWithItsStateAndCounts() {
        standIns.node(STUDIO, StandIns.RUNNING);
        standIns.node(LOCAL, StandIns.NOT_INITIALISED);
        standIns.unreachable("graphlet.local", true);

        int code = run("fleet");

        assertEquals(0, code, "the fleet was reported, whatever its states");
        assertEquals("""
                kec-studio.local: Running, last pass 2026-12-10 10:05:10; 3 kouriers, 1 waiting for the curator or in dialog, 0 set aside, 0 dead letters; version 1-SNAPSHOT
                this-mac.local (this Mac): Not initialised; 0 kouriers, 0 waiting for the curator or in dialog, 0 set aside, 0 dead letters; version 1-SNAPSHOT
                graphlet.local: Unreachable
                    graphlet.local could not be reached over ssh.
                    ssh: connect to host graphlet.local port 22: Operation timed out
                """, out());
        assertEquals("", err());
    }

    @Test
    void statusPrintsTheNodeInFullAndFailsWhenTheNodeDoesNotAnswer() {
        standIns.node(STUDIO, StandIns.RUNNING);

        assertEquals(0, run("status", "kec-studio.local"));
        assertEquals("""
                kec-studio.local: Running, last pass 2026-12-10 10:05:10; 3 kouriers, 1 waiting for the curator or in dialog, 0 set aside, 0 dead letters; version 1-SNAPSHOT
                  Node name: Komet-MacBook-0FB8
                  Folder: /Users/x/.ike/kourier
                  Background service: installed
                  Running as process 4711 since 2026-12-10 10:00:00
                  At rest: 2 kouriers
                  Failed in the last pass: mail station: mailbox not reachable
                  Station: Kernel (Kernel station)  7c9e6679-7425-40de-944b-e07fc1f90ae7
                """, out());

        assertEquals(1, run("status", "local"));
        assertEquals("", out());
        assertEquals("this-mac.local (this Mac): Not installed\n", err());

        standIns.unreachable("graphlet.local", true);
        assertEquals(1, run("status", "graphlet.local"));
        assertTrue(err().startsWith("graphlet.local: Unreachable\ngraphlet.local could not be reached over ssh."), err());
    }

    @Test
    void kouriersAndShowPrintWhatTheNodeHolds() {
        standIns.node(LOCAL, StandIns.RUNNING);

        assertEquals(0, run("kouriers", "local"));
        assertEquals(List.of(
                StandIns.KOURIER + "\tWaiting for the curator\t-\t5 of 16 commits\t1 round\t2026-12-10 10:05:10"
                        + "\tDana Example <dana@example.org>\tDraft agenda for Thursday",
                "5d1e7f0a-2b3c-4d5e-8f90-a1b2c3d4e5f6\tSettled\tReply needed\t7 of 16 commits\t2 rounds"
                        + "\t2026-12-09 00:00:00\tLee <lee@example.org>\tInvoice 12"), out().lines().toList());

        assertEquals(0, run("show", "this-mac", StandIns.KOURIER));
        assertEquals("commit 1\ncommit 2\n", out());

        assertEquals(1, run("show", "local", "no such; kourier"));
        assertTrue(err().contains("Nothing was run."), err());
        assertEquals(1, run("kouriers", "kec-studio.local"));
        assertEquals("No node is installed on kec-studio.local.\n", err());

        standIns.beside(LOCAL, "kouriers.json", "[]");
        assertEquals(0, run("kouriers", "local"));
        assertEquals("No kouriers.\n", out());
    }

    @Test
    void installInitStartAndStopActOnTheNamedMachine() {
        standIns.installScript(STUDIO, false);

        assertEquals(0, run("install", "kec-studio.local"));
        assertTrue(out().lines().toList().containsAll(List.of("Building the node", "Installed the node",
                "The node was installed on kec-studio.local.")), out());
        assertEquals(0, run("init", "kec-studio.local"));
        assertEquals("stand-in node: init done\n", out());
        assertEquals(0, run("start", "kec-studio.local"));
        assertEquals(0, run("status", "kec-studio.local"));
        assertTrue(out().startsWith("kec-studio.local: Running"), out());
        assertEquals(0, run("stop", "kec-studio.local"));
        assertEquals("stand-in node: stop done\n", out());
        assertEquals(List.of("init", "start", "status", "stop"), standIns.nodeLog(STUDIO));

        standIns.beside(STUDIO, "fail-start", "");
        assertEquals(1, run("start", "kec-studio.local"));
        assertEquals("", out());
        assertEquals("The node's command \"start\" on kec-studio.local failed (exit code 3).\n"
                + "noise before the failure\nstand-in node: start refused\n", err());

        assertEquals(1, run("install", "local"));
        assertTrue(err().startsWith("The install script is not on this-mac.local: "), err());
    }

    @Test
    void aCommandThatCannotBeUnderstoodExitsWithTwo() {
        assertEquals(2, run());
        assertTrue(err().startsWith("usage: fleet | status <host>"), err());
        assertEquals(2, run("status"));
        assertEquals(2, run("show", "local"));
        assertEquals(2, run("restart", "local"));
        assertEquals(2, run("fleet", "now"));
        assertEquals(2, run("status", "nowhere.local"));
        assertTrue(err().startsWith("No machine named nowhere.local in "), err());
        assertTrue(err().contains("The fleet is: kec-studio.local, this-mac.local (this Mac), graphlet.local."), err());
        assertEquals(List.of(), standIns.sshLog());
    }
}
