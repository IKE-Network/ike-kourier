package network.ike.kourier.dashboard;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The model the window shows, over stand-in programs and a clock the test moves: what it reads
 * of each machine, that an unreachable machine is tried again only after its wait, that a hung
 * machine does not hold up the others, and what the fleet's actions do.
 */
class FleetModelTest {

    @TempDir
    Path work;

    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-10T18:00:00Z"));
    private final InstantSource clock = now::get;

    private StandIns standIns;
    private Fleet fleet;
    private FleetMembers members;
    private FleetModel model;
    private Machine local;
    private Machine studio;
    private Machine graphlet;

    @BeforeEach
    void build() throws IOException {
        standIns = new StandIns(work);
        Path peers = Files.writeString(work.resolve("peers.conf"), "kec-studio.local\ngraphlet.local\n");
        fleet = new Fleet(peers, () -> "this-mac");
        members = new FleetMembers(standIns.membersFile());
        model = new FleetModel(fleet, new StationClient(standIns.access(Duration.ofSeconds(3))), members, clock);
        local = fleet.local();
        studio = fleet.find("kec-studio.local").orElseThrow();
        graphlet = fleet.find("graphlet.local").orElseThrow();
    }

    @AfterEach
    void close() {
        model.close();
    }

    private void poll() throws Exception {
        model.poll().get(30, TimeUnit.SECONDS);
    }

    @Test
    void eachMachineIsReadWithItsStationsAndAnUnreachableOneWaitsBeforeItIsTriedAgain() throws Exception {
        standIns.station(local, "test-1", true, ServiceKind.MAIL_ADAPTER, ServiceKind.SCORING);
        standIns.software(studio);
        standIns.unreachable("graphlet.local", true);
        poll();
        assertEquals(MachineState.INSTALLED, model.reading(local).state());
        assertEquals(List.of("test-1"), model.reading(local).stations().stream().map(StationStatus::station).toList());
        assertEquals(MachineState.INSTALLED, model.reading(studio).state());
        assertEquals(List.of(), model.reading(studio).stations());
        assertEquals(MachineState.UNREACHABLE, model.reading(graphlet).state());

        int calls = standIns.sshLog().size();
        standIns.unreachable("graphlet.local", false);
        standIns.software(graphlet);
        now.set(now.get().plusSeconds(10));
        poll();
        assertEquals(MachineState.UNREACHABLE, model.reading(graphlet).state(), "tried again too soon");
        now.set(now.get().plus(FleetModel.UNREACHABLE_RETRY));
        poll();
        assertEquals(MachineState.INSTALLED, model.reading(graphlet).state());
        assertTrue(standIns.sshLog().size() > calls);
    }

    @Test
    void aMachineThatHangsDoesNotHoldUpTheOthers() throws Exception {
        standIns.station(local, "test-1", false, ServiceKind.KERNEL);
        standIns.software(studio);
        standIns.hanging("graphlet.local", true);
        model.poll();
        long started = System.nanoTime();
        while (model.reading(studio).state() != MachineState.INSTALLED
                || model.reading(local).state() != MachineState.INSTALLED) {
            assertTrue(Duration.ofNanos(System.nanoTime() - started).toSeconds() < 2,
                    "the hung machine held up the others");
            Thread.sleep(20);
        }
        assertEquals(MachineState.CHECKING, model.reading(graphlet).state());
    }

    @Test
    void choosingAStationReadsItsKouriersAndTheChosenKouriersChain() throws Exception {
        standIns.station(local, "test-2", true, ServiceKind.KERNEL, ServiceKind.CURATOR);
        poll();
        StationRef station = new StationRef(local, "test-2");
        model.chooseStation(station);
        poll();
        long started = System.nanoTime();
        while (model.kouriers().isEmpty()) {
            assertTrue(Duration.ofNanos(System.nanoTime() - started).toSeconds() < 10);
            Thread.sleep(20);
        }
        assertEquals("Draft agenda for Thursday", model.kouriers().getFirst().subject());
        model.chooseKourier(StandIns.KOURIER).get(30, TimeUnit.SECONDS);
        assertEquals("commit 1\ncommit 2\n", model.chain());
    }

    @Test
    void theFleetsActionsAreOfferedWhenTheyMakeSenseAndDoWhatTheySay() throws Exception {
        standIns.unreachable("graphlet.local", true);
        poll();
        assertFalse(model.allowed(FleetAction.CREATE_TEST_FLEET), "this Mac has no station software");
        assertFalse(model.allowed(FleetAction.APPLY), "the fleet has no station");

        standIns.software(local);
        poll();
        assertTrue(model.allowed(FleetAction.CREATE_TEST_FLEET));
        assertTrue(model.createTestFleet().get(60, TimeUnit.SECONDS), model.fleetFailure());
        poll();
        assertTrue(model.allowed(FleetAction.APPLY));
        StationRef first = new StationRef(local, "test-1");
        StationRef second = new StationRef(local, "test-2");
        assertTrue(model.inFleet(first));
        assertTrue(model.status(second).orElseThrow().running());

        assertTrue(model.allowed(first, StationAction.LAUNCH_JUNK), "test-1 has the mail adapter");
        assertFalse(model.allowed(second, StationAction.LAUNCH_JUNK), "test-2 has none");
        assertTrue(model.allowed(second, StationAction.STOP));
        assertFalse(model.allowed(second, StationAction.START));
        assertFalse(model.allowed(second, StationAction.JOIN));
        assertTrue(model.allowed(second, StationAction.LEAVE));
        assertFalse(model.allowed(second, StationAction.INSTALL), "install is the machine's");

        standIns.software(studio);
        poll();
        assertTrue(model.machinesForANewStation().contains(studio));
        assertFalse(model.machinesForANewStation().contains(graphlet));
        assertTrue(model.addStation(studio, "studio-1", Set.of(ServiceKind.SCORING)).get(60, TimeUnit.SECONDS),
                model.fleetFailure());
        assertEquals(3, members.read().size());

        assertTrue(model.perform(first, StationAction.REMOVE).get(60, TimeUnit.SECONDS), model.failure(local));
        assertFalse(standIns.exists(local, "test-1"));
        assertEquals(2, members.read().size());
    }
}
