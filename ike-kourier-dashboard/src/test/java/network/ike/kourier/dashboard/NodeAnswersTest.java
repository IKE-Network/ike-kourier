package network.ike.kourier.dashboard;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What a node's command prints is read by field: an unknown field is passed over, a missing one
 * reads as null, zero, false or empty, and text that is not the JSON expected is a failure in
 * plain words. The words a person reads are made from the same answers.
 */
class NodeAnswersTest {

    private static final ZoneId LAS_VEGAS = ZoneId.of("America/Los_Angeles");

    @Test
    void aStatusIsReadInFull() throws NodeException {
        NodeStatus status = NodeStatus.parse(StandIns.RUNNING);

        assertEquals("Komet-MacBook-0FB8", status.machine());
        assertEquals("1-SNAPSHOT", status.version());
        assertEquals("/Users/x/.ike/kourier", status.home());
        assertTrue(status.initialised());
        assertTrue(status.agentInstalled());
        assertTrue(status.running());
        assertEquals(4711L, status.pid());
        assertEquals(Instant.parse("2026-12-10T18:00:00Z"), status.startedAt());
        assertEquals(Instant.parse("2026-12-10T18:05:10Z"), status.lastPassAt());
        assertEquals(List.of("mail station: mailbox not reachable"), status.lastPassFailures());
        assertEquals(3, status.kouriers());
        assertEquals(1, status.outstanding());
        assertEquals(2, status.atRest());
        assertEquals(0, status.setAside());
        assertEquals(0, status.deadLetters());
        assertEquals(List.of(new Station("7c9e6679-7425-40de-944b-e07fc1f90ae7", "Kernel", "Kernel station")),
                status.stations());
        assertEquals(NodeState.RUNNING, status.state());
    }

    @Test
    void missingAndNullFieldsOfAStatusReadAsNothing() throws NodeException {
        NodeStatus empty = NodeStatus.parse("{}");

        assertNull(empty.machine());
        assertNull(empty.version());
        assertFalse(empty.initialised());
        assertFalse(empty.running());
        assertNull(empty.pid());
        assertNull(empty.startedAt());
        assertNull(empty.lastPassAt());
        assertEquals(List.of(), empty.lastPassFailures());
        assertEquals(0, empty.kouriers());
        assertEquals(List.of(), empty.stations());
        assertEquals(NodeState.NOT_INITIALISED, empty.state());

        NodeStatus stopped = NodeStatus.parse(StandIns.STOPPED);
        assertNull(stopped.pid());
        assertNull(stopped.lastPassAt());
        assertEquals(NodeState.STOPPED, stopped.state());

        NodeStatus odd = NodeStatus.parse("""
                {"initialised":true,"running":"yes","kouriers":"many","lastPassAt":"yesterday",
                 "stations":[{"name":"Mail"},"not a station"],"lastPassFailures":"none"}
                """);
        assertFalse(odd.running(), "only true is true");
        assertEquals(0, odd.kouriers());
        assertNull(odd.lastPassAt());
        assertEquals(List.of(new Station("", "Mail", "")), odd.stations());
        assertEquals(List.of(), odd.lastPassFailures());
    }

    @Test
    void whatIsNotAStatusIsAFailureInPlainWords() {
        NodeException notJson = assertThrows(NodeException.class, () -> NodeStatus.parse("Usage: kourier <command>"));
        assertEquals(NodeException.Kind.UNREADABLE, notJson.kind());
        assertTrue(notJson.getMessage().startsWith("Could not read the node's status: it is not JSON"),
                notJson.getMessage());

        NodeException array = assertThrows(NodeException.class, () -> NodeStatus.parse("[]"));
        assertEquals("Could not read the node's status: it is not a JSON object.", array.getMessage());

        NodeException nothing = assertThrows(NodeException.class, () -> NodeStatus.parse("  \n"));
        assertEquals("Could not read the node's status: nothing was printed.", nothing.getMessage());
    }

    @Test
    void kouriersAreReadWithUnknownFieldsPassedOver() throws NodeException {
        List<KourierRow> rows = KourierRow.parseAll(StandIns.KOURIERS);

        assertEquals(2, rows.size());
        KourierRow first = rows.get(0);
        assertEquals(new KourierRow(StandIns.KOURIER, "Draft agenda for Thursday",
                "Dana Example <dana@example.org>", "WAITING_FOR_CURATOR", null, 5, 16, 1, 1,
                Instant.parse("2026-12-10T18:05:10Z")), first);
        assertEquals("Waiting for the curator", first.stateWords());
        assertEquals("5 of 16", first.commitsOfBudget());
        assertEquals("Reply needed", rows.get(1).disposition());
        assertEquals("Settled", rows.get(1).stateWords());
    }

    @Test
    void aKourierWithMissingFieldsAndAnUnknownStateIsStillARow() throws NodeException {
        List<KourierRow> rows = KourierRow.parseAll("""
                [{"kourier":"0b6f4c1e-58a1-4d0c-9a51-3f1f0e7c2a11","state":"HELD_FOR_REVIEW"}, 7, {}]
                """);

        assertEquals(2, rows.size());
        KourierRow row = rows.get(0);
        assertEquals("", row.subject());
        assertEquals("", row.sender());
        assertNull(row.disposition());
        assertEquals(0, row.commits());
        assertNull(row.lastChange());
        assertEquals("HELD_FOR_REVIEW", row.stateWords(), "an unknown state is shown as its own text");
        assertEquals("", rows.get(1).stateWords());

        assertEquals(List.of(), KourierRow.parseAll("[]"));
        NodeException object = assertThrows(NodeException.class, () -> KourierRow.parseAll("{}"));
        assertEquals("Could not read the node's list of kouriers: it is not a JSON array.", object.getMessage());
    }

    @Test
    void everyKnownStateHasWords() {
        assertEquals("In dialog", KourierState.wordsFor("IN_DIALOG"));
        assertEquals("Waiting for the curator", KourierState.wordsFor("WAITING_FOR_CURATOR"));
        assertEquals("Settled", KourierState.wordsFor("SETTLED"));
        assertEquals("Closed, not settled", KourierState.wordsFor("CLOSED_UNSETTLED"));
        assertEquals("Set aside", KourierState.wordsFor("SET_ASIDE"));
        assertEquals("", KourierState.wordsFor(null));
    }

    @Test
    void aMachinesLineSaysItsStateCountsAndVersionInLocalTime() throws NodeException {
        Machine machine = new Machine("kec-studio.local", false);
        NodeStatus running = NodeStatus.parse(StandIns.RUNNING);

        assertEquals("kec-studio.local: Running, last pass 2026-12-10 10:05:10; 3 kouriers, 1 waiting for the"
                        + " curator or in dialog, 0 set aside, 0 dead letters; version 1-SNAPSHOT",
                MachineWords.line(new MachineReading(machine, NodeState.RUNNING, running, null), LAS_VEGAS));
        assertEquals("kec-studio.local: Unreachable",
                MachineWords.line(new MachineReading(machine, NodeState.UNREACHABLE, null, "no answer"), LAS_VEGAS));
        assertEquals("1 kourier, 0 waiting for the curator or in dialog, 2 set aside, 1 dead letter",
                MachineWords.counts(NodeStatus.parse("{\"kouriers\":1,\"setAside\":2,\"deadLetters\":1}")));
        assertEquals("Kernel (Kernel station)  7c9e6679-7425-40de-944b-e07fc1f90ae7",
                MachineWords.station(running.stations().get(0)));
    }

    @Test
    void eachActionIsOfferedOnlyWhereItMakesSense() {
        assertTrue(NodeAction.INSTALL.allowedIn(NodeState.NOT_INSTALLED));
        assertEquals("Install", NodeAction.INSTALL.label(NodeState.NOT_INSTALLED));
        assertFalse(NodeAction.INSTALL.confirmedIn(NodeState.NOT_INSTALLED));
        for (NodeState installed : List.of(NodeState.NOT_INITIALISED, NodeState.STOPPED, NodeState.RUNNING)) {
            assertTrue(NodeAction.INSTALL.allowedIn(installed));
            assertEquals("Reinstall", NodeAction.INSTALL.label(installed));
            assertTrue(NodeAction.INSTALL.confirmedIn(installed));
        }
        assertFalse(NodeAction.INSTALL.allowedIn(NodeState.UNREACHABLE));
        assertFalse(NodeAction.INSTALL.allowedIn(NodeState.CHECKING));
        for (NodeState state : NodeState.values()) {
            assertEquals(state == NodeState.NOT_INITIALISED, NodeAction.INITIALISE.allowedIn(state));
            assertEquals(state == NodeState.STOPPED, NodeAction.START.allowedIn(state));
            assertEquals(state == NodeState.RUNNING, NodeAction.STOP.allowedIn(state));
            assertTrue(NodeAction.REFRESH.allowedIn(state));
        }
        assertTrue(NodeAction.STOP.confirmedIn(NodeState.RUNNING));
        assertFalse(NodeAction.START.confirmedIn(NodeState.STOPPED));
    }
}
