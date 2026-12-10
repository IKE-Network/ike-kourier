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
 * process starts, how it reads {@code stations}, and that a fleet configuration reaches a station on
 * its standard input, directly and through ssh.
 */
class StationClientTest {

    private static final Machine LOCAL = new Machine("this-mac.local", true);
    private static final Machine STUDIO = new Machine("kec-studio.local", false);
    private static final Machine GRAPHLET = new Machine("graphlet.local", false);

    @TempDir
    Path work;

    private StandIns standIns;
    private StationClient client;

    @BeforeEach
    void build() {
        standIns = new StandIns(work);
        client = new StationClient(standIns.access());
    }

    @Test
    void aLocalCommandRunsTheStationCommandDirectlyAndARemoteOneRunsSshWithTheFleetKey() throws StationException {
        List<String> local = client.commandLine(LOCAL, StationCommand.CREATE, "test-1", "kernel", "curator");
        assertEquals(List.of(standIns.access().stationCommand().toString(), "--station", "test-1", "create", "kernel",
                "curator"), local);

        List<String> remote = client.commandLine(STUDIO, StationCommand.STATUS, "test-2");
        assertEquals(List.of(standIns.access().ssh().toString(), "-i", standIns.access().fleetKey().toString(),
                "-o", "BatchMode=yes", "-o", "IdentitiesOnly=yes", "-o", "IdentityAgent=none",
                "-o", "ConnectTimeout=5", "--", "kec-studio.local",
                "\"$HOME/.ike/kourier/bin/kourier\" '--station' 'test-2' 'status'"), remote);

        assertEquals("\"$HOME/.ike/kourier/bin/kourier\" 'stations'",
                client.commandLine(STUDIO, StationCommand.STATIONS, null).getLast());
    }

    @Test
    void aBadNameRoleOrArgumentIsRefusedBeforeAnyProcessStarts() {
        standIns.software(LOCAL);
        List<StationException> refused = new ArrayList<>();
        refused.add(assertThrows(StationException.class, () -> client.run(LOCAL, StationCommand.STATUS, "Test One")));
        refused.add(assertThrows(StationException.class, () -> client.run(LOCAL, StationCommand.STATUS, "-x")));
        refused.add(assertThrows(StationException.class, () -> client.run(LOCAL, StationCommand.STATUS, null)));
        refused.add(assertThrows(StationException.class, () -> client.run(LOCAL, StationCommand.STATIONS, "test-1")));
        refused.add(assertThrows(StationException.class, () -> client.run(LOCAL, StationCommand.CREATE, "test-1")));
        refused.add(assertThrows(StationException.class,
                () -> client.launchTest(STUDIO, "test-1", "junk; rm -rf /")));
        refused.add(assertThrows(StationException.class,
                () -> client.run(new Machine("-oProxyCommand=evil", false), StationCommand.STATIONS, null)));
        refused.add(assertThrows(StationException.class, () -> ServiceKind.of("juggler")));
        for (StationException e : refused) {
            assertEquals(StationException.Kind.REFUSED, e.kind(), e.getMessage());
        }
        assertEquals(List.of(), standIns.stationLog(LOCAL));
        assertEquals(List.of(), standIns.sshLog());
    }

    @Test
    void stationsReadsEveryStationOfAMachineAndNoneWhenItHasNone() throws StationException {
        standIns.software(STUDIO);
        assertEquals(List.of(), client.stations(STUDIO));
        assertEquals(MachineState.INSTALLED, client.read(STUDIO).state());

        standIns.station(STUDIO, "alpha", true, ServiceKind.MAIL_ADAPTER, ServiceKind.SCORING);
        standIns.station(STUDIO, "beta", false, ServiceKind.KERNEL);
        List<StationStatus> stations = client.stations(STUDIO);
        assertEquals(List.of("alpha", "beta"), stations.stream().map(StationStatus::station).toList());
        assertEquals(StationState.RUNNING, stations.get(0).state());
        assertEquals(StationState.STOPPED, stations.get(1).state());
        assertTrue(stations.get(0).takesMail());
        assertFalse(stations.get(1).takesMail());

        // Fields the dashboard does not know are passed over.
        standIns.beside(STUDIO, "stations.json", "[" + StandIns.RUNNING + "]");
        StationStatus parsed = client.stations(STUDIO).getFirst();
        assertEquals("test-2", parsed.station());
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
    void aFleetConfigurationReachesTheStationOnItsStandardInputHereAndOverSsh() throws StationException {
        standIns.station(LOCAL, "here", false, ServiceKind.KERNEL);
        standIns.station(STUDIO, "there", false, ServiceKind.SCORING);
        String configuration = "{\"stations\":[{\"host\":\"kec-studio.local\",\"note\":\"it's \\\"quoted\\\" $HOME\"}]}";
        client.applyFleet(LOCAL, "here", configuration);
        client.applyFleet(STUDIO, "there", configuration);
        assertEquals(configuration, standIns.received(LOCAL, "here"));
        assertEquals(configuration, standIns.received(STUDIO, "there"));
        // Never on a command line.
        for (String line : standIns.sshLog()) {
            assertFalse(line.contains("stations\""), line);
        }
        assertEquals("\"$HOME/.ike/kourier/bin/kourier\" '--station' 'there' 'apply-fleet'",
                standIns.sshLog().getLast());
        assertFalse(new String(configuration.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8).isEmpty());
    }

    @Test
    void createCardStartStopLaunchAndRemoveRunTheStationsCommands() throws StationException {
        standIns.software(STUDIO);
        client.create(STUDIO, "alpha", List.of(ServiceKind.MAIL_ADAPTER, ServiceKind.SCORING));
        assertEquals(List.of("mail-adapter", "scoring"), standIns.roles(STUDIO, "alpha"));
        assertTrue(client.card(STUDIO, "alpha").contains("\"station\":\"alpha\""));
        client.start(STUDIO, "alpha");
        assertTrue(standIns.running(STUDIO, "alpha"));
        assertEquals(StandIns.LAUNCHED, client.launchTest(STUDIO, "alpha", "junk"));
        StationException running = assertThrows(StationException.class, () -> client.remove(STUDIO, "alpha"));
        assertTrue(running.getMessage().contains("Stop it before removing it"), running.getMessage());
        client.stop(STUDIO, "alpha");
        client.remove(STUDIO, "alpha");
        assertFalse(standIns.exists(STUDIO, "alpha"));

        standIns.station(STUDIO, "beta", false, ServiceKind.KERNEL);
        StationException noAdapter = assertThrows(StationException.class, () -> client.launchTest(STUDIO, "beta", "junk"));
        assertEquals(StationException.Kind.FAILED, noAdapter.kind());
        assertTrue(noAdapter.getMessage().contains("no mail adapter"), noAdapter.getMessage());
    }

    @Test
    void aCommandThatHangsIsStoppedAtItsTimeLimit() {
        StationClient quick = new StationClient(standIns.access(Duration.ofMillis(800)));
        standIns.software(LOCAL);
        standIns.beside(LOCAL, "hang", "");
        long started = System.nanoTime();
        StationException e = assertThrows(StationException.class, () -> quick.stations(LOCAL));
        assertEquals(StationException.Kind.TIMED_OUT, e.kind());
        assertTrue(Duration.ofNanos(System.nanoTime() - started).toSeconds() < 10);
    }

    @Test
    void installRunsTheScriptOfThatMachineAndPassesOnItsLines() throws StationException {
        standIns.installScript(STUDIO, false);
        List<String> lines = new ArrayList<>();
        client.install(STUDIO, lines::add);
        assertTrue(lines.contains("Building the station"), lines.toString());
        assertTrue(lines.contains("Installed the station"), lines.toString());
        assertEquals(MachineState.INSTALLED, client.read(STUDIO).state());

        standIns.installScript(GRAPHLET, true);
        StationException failed = assertThrows(StationException.class, () -> client.install(GRAPHLET, null));
        assertTrue(failed.getMessage().contains("the build failed"), failed.getMessage());
    }
}
