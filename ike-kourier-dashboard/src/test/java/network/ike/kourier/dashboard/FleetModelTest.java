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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The model the window shows, without JavaFX and against stand-in programs: it reads every
 * machine on a thread of its own, leaves an unreachable machine alone for its back-off, lists the
 * chosen machine's kouriers, reads the chosen kourier's chain again when its commits change, and
 * reads a machine again after something is done to its node.
 */
class FleetModelTest {

    private static final Machine LOCAL = new Machine("this-mac", true);
    private static final Machine STUDIO = new Machine("kec-studio.local", false);
    private static final Machine GRAPHLET = new Machine("graphlet.local", false);

    @TempDir
    Path work;

    private StandIns standIns;
    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-10T18:00:00Z"));
    private final InstantSource clock = now::get;
    private final AtomicInteger changes = new AtomicInteger();
    private FleetModel model;

    @BeforeEach
    void writeTheStandIns() throws IOException {
        standIns = new StandIns(work);
        model = model(Duration.ofSeconds(10));
    }

    @AfterEach
    void stop() {
        model.close();
    }

    private FleetModel model(Duration commandTimeout) throws IOException {
        Path peers = Files.writeString(work.resolve("peers.conf"), "kec-studio.local\nthis-mac.local\ngraphlet.local\n");
        Fleet fleet = new Fleet(peers, () -> "this-mac");
        FleetModel made = new FleetModel(fleet, new NodeClient(standIns.access(commandTimeout)), clock);
        made.addListener(changes::incrementAndGet);
        return made;
    }

    private Machine local() {
        return model.machines().get(1);
    }

    private static void await(CompletableFuture<?> future) throws Exception {
        future.get(30, TimeUnit.SECONDS);
    }

    private static void awaitThat(BooleanSupplier condition, Duration within) throws InterruptedException {
        long deadline = System.nanoTime() + within.toNanos();
        while (!condition.getAsBoolean()) {
            assertTrue(System.nanoTime() < deadline, "not within " + within);
            Thread.sleep(10);
        }
    }

    @Test
    void aPollReadsEveryMachineAndTellsItsListeners() throws Exception {
        standIns.node(STUDIO, StandIns.RUNNING);
        standIns.node(LOCAL, StandIns.STOPPED);
        standIns.unreachable("graphlet.local", true);
        assertEquals(List.of(STUDIO, new Machine("this-mac.local", true), GRAPHLET), model.machines());
        for (Machine machine : model.machines()) {
            assertEquals(NodeState.CHECKING, model.reading(machine).state());
        }

        await(model.poll());

        assertEquals(NodeState.RUNNING, model.reading(STUDIO).state());
        assertEquals(3, model.reading(STUDIO).status().kouriers());
        assertEquals(NodeState.STOPPED, model.reading(local()).state());
        assertEquals(NodeState.UNREACHABLE, model.reading(GRAPHLET).state());
        assertEquals("", model.failure(STUDIO));
        assertTrue(model.failure(GRAPHLET).startsWith("graphlet.local could not be reached over ssh."));
        assertTrue(changes.get() >= 3, "each reading was announced");
        assertEquals(List.of(), model.kouriers(), "no machine is chosen, so no kouriers are listed");
        assertEquals(List.of("status"), standIns.nodeLog(STUDIO));

        standIns.beside(STUDIO, "status.json", StandIns.STOPPED);
        await(model.poll());
        assertEquals(NodeState.STOPPED, model.reading(STUDIO).state());
    }

    @Test
    void anUnreachableMachineIsTriedAgainNoSoonerThanItsBackOff() throws Exception {
        standIns.node(STUDIO, StandIns.RUNNING);
        standIns.unreachable("graphlet.local", true);

        await(model.poll());
        assertEquals(1, callsTo("graphlet.local"));
        assertEquals(1, callsTo("kec-studio.local"));

        now.set(now.get().plusSeconds(5));
        await(model.poll());
        now.set(now.get().plusSeconds(24));
        await(model.poll());
        assertEquals(1, callsTo("graphlet.local"), "left alone for 30 seconds");
        assertEquals(3, callsTo("kec-studio.local"), "a reachable machine is read on every poll");

        standIns.unreachable("graphlet.local", false);
        standIns.node(GRAPHLET, StandIns.RUNNING);
        now.set(now.get().plusSeconds(1));
        await(model.poll());
        assertEquals(2, callsTo("graphlet.local"));
        assertEquals(NodeState.RUNNING, model.reading(GRAPHLET).state());
        assertEquals("", model.failure(GRAPHLET), "a failure is forgotten when the reading next succeeds");

        standIns.unreachable("graphlet.local", true);
        await(model.poll());
        assertEquals(NodeState.UNREACHABLE, model.reading(GRAPHLET).state());
        await(model.refresh(GRAPHLET));
        assertEquals(4, callsTo("graphlet.local"), "Refresh does not wait for the back-off");
    }

    private long callsTo(String host) {
        // Machines are read at once, so the lines of their calls interleave: a host is one line of each call.
        return standIns.sshLog().stream().filter(host::equals).count();
    }

    @Test
    void aMachineThatHangsDoesNotDelayAnother() throws Exception {
        model.close();
        model = model(Duration.ofSeconds(4));
        standIns.node(STUDIO, StandIns.RUNNING);
        standIns.node(LOCAL, StandIns.RUNNING);
        standIns.hanging("graphlet.local", true);

        long before = System.nanoTime();
        CompletableFuture<Void> all = model.poll();
        awaitThat(() -> model.reading(STUDIO).state() == NodeState.RUNNING
                && model.reading(local()).state() == NodeState.RUNNING, Duration.ofSeconds(3));
        Duration others = Duration.ofNanos(System.nanoTime() - before);

        assertEquals(NodeState.CHECKING, model.reading(GRAPHLET).state(), "the hung machine is still being read");
        assertFalse(all.isDone());
        assertTrue(others.compareTo(Duration.ofSeconds(3)) < 0, "the others were read in " + others);

        CompletableFuture<Void> second = model.poll();
        await(second);
        assertEquals(1, callsTo("graphlet.local"), "a machine being read is not read a second time at once");

        await(all);
        assertEquals(NodeState.FAILED, model.reading(GRAPHLET).state());
        assertTrue(model.failure(GRAPHLET).contains("did not finish within 4 seconds and was stopped"),
                model.failure(GRAPHLET));
    }

    @Test
    void theChosenMachinesKouriersAreListedAndTheChosenKouriersChainIsReadAgainWhenItsCommitsChange()
            throws Exception {
        standIns.node(STUDIO, StandIns.RUNNING);
        standIns.node(LOCAL, StandIns.RUNNING);

        model.choose(STUDIO);
        await(model.refresh(STUDIO));
        assertEquals(2, model.kouriers().size());
        assertEquals("", model.chain());

        await(model.chooseKourier(StandIns.KOURIER));
        assertEquals("commit 1\ncommit 2\n", model.chain());
        assertEquals(StandIns.KOURIER, model.chosenKourier().orElseThrow());

        standIns.beside(STUDIO, "chain-" + StandIns.KOURIER + ".txt", "something else\n");
        await(model.poll());
        await(model.poll());
        assertEquals("commit 1\ncommit 2\n", model.chain(), "the same count of commits: the chain is not read again");
        assertEquals(1, standIns.nodeLog(STUDIO).stream().filter(line -> line.startsWith("show ")).count());

        standIns.beside(STUDIO, "kouriers.json", StandIns.KOURIERS.replace("\"commits\":5", "\"commits\":6"));
        standIns.beside(STUDIO, "chain-" + StandIns.KOURIER + ".txt", "commit 1\ncommit 2\ncommit 3\n");
        await(model.poll());
        assertEquals(6, model.kouriers().get(0).commits());
        assertEquals("commit 1\ncommit 2\ncommit 3\n", model.chain());
        assertEquals(List.of(), standIns.nodeLog(LOCAL).stream().filter(line -> !line.equals("status")).toList(),
                "only the chosen machine is asked for its kouriers");

        standIns.beside(STUDIO, "fail-kouriers", "");
        await(model.poll());
        assertTrue(model.failure(STUDIO).contains("stand-in node: kouriers refused"), model.failure(STUDIO));
        assertEquals(2, model.kouriers().size(), "what was last listed stays");
        standIns.removeBeside(STUDIO, "fail-kouriers");
        await(model.poll());
        assertEquals("", model.failure(STUDIO));

        model.choose(local());
        assertEquals("", model.chain());
        assertTrue(model.chosenKourier().isEmpty());
        await(model.refresh(local()));
        assertEquals(2, model.kouriers().size());
    }

    @Test
    void whatIsDoneToANodeIsFollowedByAReadingOfItsMachine() throws Exception {
        standIns.installScript(STUDIO, false);
        await(model.poll());
        assertEquals(NodeState.NOT_INSTALLED, model.reading(STUDIO).state());
        assertTrue(model.allowed(STUDIO, NodeAction.INSTALL));
        assertFalse(model.allowed(STUDIO, NodeAction.START));

        assertTrue(model.perform(STUDIO, NodeAction.INSTALL).get(30, TimeUnit.SECONDS));
        assertEquals(NodeState.NOT_INITIALISED, model.reading(STUDIO).state());
        assertEquals(List.of("Building the node", "Installed the node", "a warning from the build"),
                model.installOutput(STUDIO).stream().sorted().toList());
        assertEquals("The node was installed on kec-studio.local.", model.lastAnswer(STUDIO));
        assertTrue(model.allowed(STUDIO, NodeAction.INITIALISE));

        assertTrue(model.perform(STUDIO, NodeAction.INITIALISE).get(30, TimeUnit.SECONDS));
        assertEquals(NodeState.STOPPED, model.reading(STUDIO).state());
        assertTrue(model.perform(STUDIO, NodeAction.START).get(30, TimeUnit.SECONDS));
        assertEquals(NodeState.RUNNING, model.reading(STUDIO).state());
        assertEquals("stand-in node: start done", model.lastAnswer(STUDIO));
        assertTrue(model.allowed(STUDIO, NodeAction.STOP));
        assertFalse(model.allowed(STUDIO, NodeAction.START));

        standIns.beside(STUDIO, "fail-stop", "");
        assertFalse(model.perform(STUDIO, NodeAction.STOP).get(30, TimeUnit.SECONDS));
        assertEquals(NodeState.RUNNING, model.reading(STUDIO).state());
        assertEquals("The node's command \"stop\" on kec-studio.local failed (exit code 3).\n"
                + "noise before the failure\nstand-in node: stop refused", model.failure(STUDIO));
        assertEquals("", model.lastAnswer(STUDIO));

        standIns.removeBeside(STUDIO, "fail-stop");
        assertTrue(model.perform(STUDIO, NodeAction.STOP).get(30, TimeUnit.SECONDS));
        assertEquals(NodeState.STOPPED, model.reading(STUDIO).state());
        assertEquals("", model.failure(STUDIO), "the failure is forgotten once the same thing succeeds");
        assertTrue(model.underWay(STUDIO).isEmpty());
    }

    @Test
    void aSecondActionOnANodeIsRefusedWhileOneIsUnderWay() throws Exception {
        model.close();
        model = model(Duration.ofSeconds(3));
        standIns.node(LOCAL, StandIns.STOPPED);
        await(model.poll());
        standIns.beside(LOCAL, "hang", "");

        CompletableFuture<Boolean> start = model.perform(local(), NodeAction.START);
        assertEquals(NodeAction.START, model.underWay(local()).orElseThrow());
        assertFalse(model.allowed(local(), NodeAction.START));
        assertFalse(model.allowed(local(), NodeAction.INSTALL));
        assertTrue(model.allowed(local(), NodeAction.REFRESH));

        assertFalse(model.perform(local(), NodeAction.INSTALL).get(5, TimeUnit.SECONDS));
        assertEquals("Reinstall was not run on this-mac.local: starting is still under way there.",
                model.failure(local()));

        assertFalse(start.get(30, TimeUnit.SECONDS), "the hung start was stopped at its time limit");
        standIns.removeBeside(LOCAL, "hang");
        await(model.refresh(local()));
        assertEquals("The node's command \"start\" on this-mac.local did not finish within 3 seconds and was stopped.",
                model.failure(local()));
        assertEquals(List.of(), standIns.installLog());
    }

    @Test
    void aStartedModelPollsByItselfUntilStopped() throws Exception {
        standIns.node(STUDIO, StandIns.RUNNING);

        model.start();
        model.start();
        assertTrue(model.started());
        awaitThat(() -> model.reading(STUDIO).state() == NodeState.RUNNING, Duration.ofSeconds(10));
        model.stop();

        assertFalse(model.started());
    }
}
