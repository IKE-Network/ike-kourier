package network.ike.kourier.runner;

import network.ike.kourier.Commit;
import network.ike.kourier.Ids;
import network.ike.kourier.KourierFile;
import network.ike.kourier.KourierPattern;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.KourierView;
import network.ike.kourier.MailKourier;
import network.ike.kourier.api.KourierNode.Receipt;
import network.ike.kourier.api.Station;
import network.ike.kourier.effect.EffectorStation;
import network.ike.kourier.keys.FileKeyVault;
import network.ike.kourier.node.file.FileKourierNode;
import network.ike.kourier.runner.PassReport.Stage;
import network.ike.kourier.station.scoring.ScoringHistory;
import network.ike.kourier.station.scoring.ScoringStation;
import network.ike.kourier.transport.FileKourierTransport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static network.ike.kourier.runner.TriageBench.CURATOR;
import static network.ike.kourier.runner.TriageBench.EFFECTOR;
import static network.ike.kourier.runner.TriageBench.KERNEL;
import static network.ike.kourier.runner.TriageBench.KOURIER;
import static network.ike.kourier.runner.TriageBench.LANGUAGE;
import static network.ike.kourier.runner.TriageBench.MAIL_ADAPTER;
import static network.ike.kourier.runner.TriageBench.SCORING;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The station runner driving mail triage with no other orchestrator: the real stations, a real
 * file node or two, the file transport between them, an IMAP server and a stand-in for the
 * model on 127.0.0.1. The tests supply every time, and nothing sleeps.
 */
class StationRunnerTest {

    private static final Instant T0 = Instant.parse("2026-12-09T08:00:00Z");
    private static final long HOP_BUDGET = 16L;

    @TempDir
    Path folder;

    private TriageBench bench;

    /** Stops the servers. */
    @AfterEach
    void stop() {
        if (bench != null) {
            bench.close();
        }
    }

    private static UUID concept(KourierView.Entry entry, KourierPattern pattern, String field) {
        return Ids.uuid(entry.field(pattern, field).getPublicId());
    }

    private static List<String> names(Path directory) throws IOException {
        try (Stream<Path> files = Files.list(directory)) {
            return files.map(file -> file.getFileName().toString()).sorted().toList();
        }
    }

    /** Checks the mail server holds the message flagged and one reply draft, and sent nothing. */
    private void assertEffectCarriedOut() throws Exception {
        List<LocalMailServer.Held> inbox = bench.mail.held("INBOX");
        assertEquals(1, inbox.size());
        assertEquals("\\Flagged", inbox.getFirst().flags());
        List<LocalMailServer.Held> drafts = bench.mail.held("Drafts");
        assertEquals(1, drafts.size());
        assertEquals(List.of("robin@example.org"), drafts.getFirst().recipients());
        assertEquals("\\Draft", drafts.getFirst().flags());
        assertEquals(List.of(), bench.mail.held("Sent"));
        assertEquals(List.of(), bench.mail.held("Archive"));
    }

    /** Checks a settled, effected kourier as a node stores it. */
    private void assertSettledAndRecorded(FileKourierNode node) throws Exception {
        byte[] stored = Files.readAllBytes(node.file(KOURIER).orElseThrow());
        List<Commit> recorded = KourierFile.read(stored);
        assertEquals(KOURIER, KourierFile.verify(recorded, bench.registry));
        assertEquals(recorded, node.commits(KOURIER).orElseThrow());
        List<Commit> heads = KourierFile.heads(recorded);
        assertEquals(1, heads.size());
        assertEquals(EFFECTOR, heads.getFirst().author());
        KourierView view = KourierView.of(recorded);
        assertEquals(List.of(), view.outstandingRequests());
        assertEquals(KourierTerm.SETTLE_THREAD.id(),
                concept(TriageBench.roundClose(recorded, 2), KourierPattern.ROUND_CLOSE, "Routing decision"));
        UUID dispositionId = MailKourier.singleton(KOURIER, "disposition");
        KourierView.Entry disposition = view.history(dispositionId).getLast();
        assertEquals(KourierTerm.THREAD_SETTLED.id(),
                concept(disposition, KourierPattern.KOURIER_DISPOSITION, "Thread outcome"));
        assertEquals(KourierTerm.REPLY_NEEDED.id(),
                concept(disposition, KourierPattern.KOURIER_DISPOSITION, "Chosen disposition"));
        assertEquals(2, view.latest(KourierPattern.EFFECT_RECORD).size());
        assertEquals(1, view.history(EffectorStation.effectRecordId(dispositionId, EFFECTOR, 0)).size());
        assertEquals(1, TriageBench.by(recorded, EFFECTOR).size(), "the effect was recorded once");
        assertEquals(1, TriageBench.by(recorded, LANGUAGE).size());
        assertEquals(1, bench.api.requests().size(), "the model was asked once");
    }

    /**
     * The end-to-end scenario with the runner as the only orchestrator: launch, two blind
     * bundles, round one surfaced, the runner quiet while the curator decides, then settled and
     * effected after the curator's file arrives in the delivery folder, and nothing more after.
     */
    @Test
    void oneNodeCarriesAMessageToItsEffectUnattended() throws Exception {
        bench = new TriageBench(folder, false, HOP_BUDGET);
        FileKourierNode node = FileKourierNode.open(bench.folderA, bench.registry);
        StationRunner runner = bench.allOn(node).build();
        List<LocalMailServer.Held> inboxAtStart = bench.mail.held("INBOX");

        RunReport first = runner.runUntilQuiet(T0, 10);
        assertTrue(first.quiet());
        assertEquals(List.of(), first.failures());
        assertEquals(List.of(KOURIER), first.passes().getFirst().launched());
        List<Commit> surfaced = node.commits(KOURIER).orElseThrow();
        Commit launch = surfaced.getFirst();
        assertEquals(MAIL_ADAPTER, launch.author());

        // Two blind bundles: each was shown the launch commit and nothing else.
        List<Commit> scored = TriageBench.by(surfaced, SCORING);
        List<Commit> read = TriageBench.by(surfaced, LANGUAGE);
        assertEquals(1, read.size());
        assertEquals(List.of(launch.id()), scored.getFirst().priors());
        assertEquals(List.of(launch.id()), read.getFirst().priors());
        // The scoring station is not finished after its first bundle: in the next pass it sees
        // the language station's recommendation and scores it. The kernel waits for a pass in
        // which no contributing station writes, so round one closes over all three bundles.
        assertEquals(2, scored.size());
        assertEquals(Set.of(scored.getFirst().id(), read.getFirst().id()), new HashSet<>(scored.getLast().priors()));
        assertEquals(5, surfaced.size());

        KourierView.Entry closeOne = TriageBench.roundClose(surfaced, 1);
        assertNotNull(closeOne);
        assertEquals(KourierTerm.SURFACE_TO_CURATOR.id(),
                concept(closeOne, KourierPattern.ROUND_CLOSE, "Routing decision"));
        assertEquals(Set.of(scored.getFirst().id(), read.getFirst().id(), scored.getLast().id()),
                new HashSet<>(TriageBench.uuids(closeOne.field(KourierPattern.ROUND_CLOSE, "Cast bundles"))));
        assertEquals(List.of(), TriageBench.uuids(closeOne.field(KourierPattern.ROUND_CLOSE, "Side-logged bundles")));
        assertEquals(List.of(KERNEL), KourierFile.heads(surfaced).stream().map(Commit::author).toList());
        assertNull(TriageBench.roundClose(surfaced, 2));
        assertEquals(1, bench.api.requests().size());
        assertEquals(inboxAtStart, bench.mail.held("INBOX"), "nothing changes in the store before the effect");

        // The runner is quiet while it waits for the curator, however much later it is asked.
        RunReport waiting = runner.runUntilQuiet(T0.plus(Duration.ofHours(2)), 10);
        assertTrue(waiting.quiet());
        assertEquals(1, waiting.passes().size());
        assertEquals(List.of(), waiting.failures());
        assertEquals(surfaced, node.commits(KOURIER).orElseThrow());

        // The curator is a person, not a station of the runner: the ratification arrives as a
        // kourier file in the node's delivery folder.
        Commit ratified = bench.ratification(surfaced);
        bench.deliver(bench.locatorA, KourierFile.merge(surfaced, List.of(ratified)));
        RunReport second = runner.runUntilQuiet(T0.plus(Duration.ofHours(3)), 10);
        assertTrue(second.quiet());
        assertEquals(List.of(), second.failures());
        assertEquals(Optional.of(Receipt.ACCEPTED), second.passes().getFirst().takenIn().getFirst().receipt());
        // The kernel settles in the pass that takes the ratification in, and the effector acts in
        // the pass after it.
        assertEquals(List.of(Phase.CLOSE),
                second.passes().get(0).contributions().stream().map(PassReport.Contribution::phase).toList());
        assertEquals(List.of(Phase.EFFECT),
                second.passes().get(1).contributions().stream().map(PassReport.Contribution::phase).toList());
        assertEquals(3, second.passes().size());
        assertEquals(8, node.commits(KOURIER).orElseThrow().size());
        assertSettledAndRecorded(node);
        assertEffectCarriedOut();
        assertFalse(node.isSetAside(KOURIER));

        // A further run changes nothing in the node or in the mail server.
        byte[] stored = Files.readAllBytes(node.file(KOURIER).orElseThrow());
        List<String> nodeFiles = names(node.folder());
        List<String> accepted = names(node.folder().resolve(FileKourierNode.ACCEPTED_FOLDER));
        List<LocalMailServer.Held> inbox = bench.mail.held("INBOX");
        List<LocalMailServer.Held> drafts = bench.mail.held("Drafts");
        RunReport third = runner.runUntilQuiet(T0.plus(Duration.ofHours(4)), 10);
        assertTrue(third.quiet());
        assertEquals(1, third.passes().size());
        assertEquals(List.of(), third.failures());
        assertEquals(List.of(), third.passes().getFirst().takenIn());
        assertArrayEquals(stored, Files.readAllBytes(node.file(KOURIER).orElseThrow()));
        assertEquals(nodeFiles, names(node.folder()));
        assertEquals(accepted, names(node.folder().resolve(FileKourierNode.ACCEPTED_FOLDER)));
        assertEquals(List.of(), names(node.folder().resolve(FileKourierNode.DELIVERY_FOLDER)));
        assertEquals(List.of(), names(node.folder().resolve(FileKourierNode.DEAD_LETTER_FOLDER)));
        assertEquals(inbox, bench.mail.held("INBOX"));
        assertEquals(drafts, bench.mail.held("Drafts"));
        assertEquals(1, bench.api.requests().size());
    }

    /** One pass shows both contributing stations the same snapshot: the launch commit alone. */
    @Test
    void contributingStationsOfOneNodeAreBlindToEachOtherWithinAPass() throws Exception {
        bench = new TriageBench(folder, false, HOP_BUDGET);
        FileKourierNode node = FileKourierNode.open(bench.folderA, bench.registry);
        StationRunner runner = bench.allOn(node).build();

        PassReport pass = runner.runOnce(T0);
        assertEquals(List.of(), pass.failures());
        assertEquals(List.of(Phase.CONTRIBUTE, Phase.CONTRIBUTE),
                pass.contributions().stream().map(PassReport.Contribution::phase).toList());
        assertEquals(List.of(SCORING, LANGUAGE),
                pass.contributions().stream().map(PassReport.Contribution::station).toList());
        List<Commit> commits = node.commits(KOURIER).orElseThrow();
        assertEquals(3, commits.size());
        Commit launch = commits.getFirst();
        assertEquals(List.of(launch.id()), TriageBench.by(commits, SCORING).getFirst().priors());
        assertEquals(List.of(launch.id()), TriageBench.by(commits, LANGUAGE).getFirst().priors());
        assertEquals(2, KourierFile.heads(commits).size());
        assertNull(TriageBench.roundClose(commits, 1), "the kernel does not close in a pass that contributed");
    }

    /** With a quiet period the kernel leaves the round open until the kourier has rested. */
    @Test
    void theKernelWaitsOutTheQuietPeriodBeforeItClosesARound() throws Exception {
        bench = new TriageBench(folder, false, HOP_BUDGET);
        FileKourierNode node = FileKourierNode.open(bench.folderA, bench.registry);
        StationRunner runner = bench.allOn(node).quietPeriod(Duration.ofMinutes(1)).build();

        RunReport arrived = runner.runUntilQuiet(T0, 10);
        assertTrue(arrived.quiet());
        assertEquals(List.of(), arrived.failures());
        assertEquals(List.of(KOURIER), arrived.passes().getLast().heldForQuiet());
        List<Commit> open = node.commits(KOURIER).orElseThrow();
        assertEquals(4, open.size(), "the launch commit and three bundles");
        assertNull(TriageBench.roundClose(open, 1));

        PassReport early = runner.runOnce(T0.plusSeconds(59));
        assertEquals(List.of(KOURIER), early.heldForQuiet());
        assertTrue(early.quiet());
        assertNull(TriageBench.roundClose(node.commits(KOURIER).orElseThrow(), 1));

        PassReport later = runner.runOnce(T0.plusSeconds(60));
        assertEquals(List.of(), later.heldForQuiet());
        assertEquals(List.of(KERNEL), later.contributions().stream().map(PassReport.Contribution::station).toList());
        assertNotNull(TriageBench.roundClose(node.commits(KOURIER).orElseThrow(), 1));
    }

    /** The two runners of the two-node tests. */
    private record TwoNodes(FileKourierNode nodeA, StationRunner runnerA, FileKourierNode nodeB,
                            StationRunner runnerB) {
    }

    private StationRunner runnerA(FileKourierNode nodeA) {
        return StationRunner.on(nodeA, bench.registry)
                .launcher(MAIL_ADAPTER, bench.launcher(nodeA))
                .station(Phase.CONTRIBUTE, bench.scoring)
                .transport(bench.transport)
                .build();
    }

    private StationRunner runnerB(FileKourierNode nodeB) {
        return StationRunner.on(nodeB, bench.registry)
                .station(Phase.CONTRIBUTE, bench.language)
                .station(Phase.CLOSE, bench.kernel)
                .station(Phase.EFFECT, bench.effector)
                .transport(bench.transport)
                .quietPeriod(Duration.ofSeconds(25))
                .build();
    }

    /**
     * Drives the two runners in turn, B and then A, ten seconds apart, and stands in for the
     * curator once: when node B holds round one and no ratification, the ratification is put
     * into node B's delivery folder.
     *
     * @return the reports, in the order the passes ran
     */
    private List<PassReport> alternate(TwoNodes nodes, Instant start, int rounds) throws Exception {
        List<PassReport> reports = new ArrayList<>();
        Instant now = start;
        for (int round = 0; round < rounds; round++) {
            reports.add(nodes.runnerB().runOnce(now));
            now = now.plusSeconds(10);
            reports.add(nodes.runnerA().runOnce(now));
            now = now.plusSeconds(10);
            Optional<List<Commit>> held = nodes.nodeB().commits(KOURIER);
            if (held.isPresent() && TriageBench.roundClose(held.get(), 1) != null
                    && TriageBench.by(held.get(), CURATOR).isEmpty()) {
                bench.deliver(bench.locatorB, KourierFile.merge(held.get(),
                        List.of(bench.ratification(held.get()))));
            }
        }
        return reports;
    }

    /** Checks both nodes hold the same settled, effected kourier, byte for byte. */
    private void assertBothNodesAgree(TwoNodes nodes) throws Exception {
        assertSettledAndRecorded(nodes.nodeA());
        assertSettledAndRecorded(nodes.nodeB());
        Path fileA = nodes.nodeA().file(KOURIER).orElseThrow();
        Path fileB = nodes.nodeB().file(KOURIER).orElseThrow();
        assertEquals(fileA.getFileName(), fileB.getFileName());
        assertArrayEquals(Files.readAllBytes(fileA), Files.readAllBytes(fileB));
        assertEffectCarriedOut();

        // Both first bundles are cast in round one, and nothing is side-logged in either round.
        List<Commit> commits = nodes.nodeB().commits(KOURIER).orElseThrow();
        KourierView.Entry closeOne = TriageBench.roundClose(commits, 1);
        List<UUID> cast = TriageBench.uuids(closeOne.field(KourierPattern.ROUND_CLOSE, "Cast bundles"));
        assertTrue(cast.contains(TriageBench.by(commits, SCORING).getFirst().id()));
        assertTrue(cast.contains(TriageBench.by(commits, LANGUAGE).getFirst().id()));
        assertEquals(List.of(), TriageBench.uuids(closeOne.field(KourierPattern.ROUND_CLOSE, "Side-logged bundles")));
        assertEquals(List.of(), TriageBench.uuids(TriageBench.roundClose(commits, 2)
                .field(KourierPattern.ROUND_CLOSE, "Side-logged bundles")));
        assertEquals(KourierTerm.SURFACE_TO_CURATOR.id(),
                concept(closeOne, KourierPattern.ROUND_CLOSE, "Routing decision"));
    }

    /**
     * Two nodes with the file transport between them reach the same settled, effected state,
     * hold the same bytes, and never deliver a file the receiver already holds.
     */
    @Test
    void twoNodesReachTheSameSettledStateOverTheFileTransport() throws Exception {
        bench = new TriageBench(folder, true, HOP_BUDGET);
        FileKourierNode nodeA = FileKourierNode.open(bench.folderA, bench.registry);
        FileKourierNode nodeB = FileKourierNode.open(bench.folderB, bench.registry);
        TwoNodes nodes = new TwoNodes(nodeA, runnerA(nodeA), nodeB, runnerB(nodeB));

        List<PassReport> reports = alternate(nodes, T0, 12);

        assertBothNodesAgree(nodes);
        int takenIn = 0;
        for (PassReport report : reports) {
            assertEquals(List.of(), report.failures());
            assertEquals(List.of(), report.resends(), "every head was answered within the first wait");
            for (PassReport.TakenIn taken : report.takenIn()) {
                assertEquals(Optional.of(Receipt.ACCEPTED), taken.receipt(),
                        "no file is delivered to a node that already holds all of it");
                takenIn++;
            }
        }
        // Node B takes in three files: node A's first bundle, node A's score of the language
        // station's recommendation, and the curator's ratification. Node A takes in four: the
        // language bundle, each of the two Round closes, and the effect.
        assertEquals(7, takenIn);
        assertTrue(reports.getLast().quiet());
        assertTrue(reports.get(reports.size() - 2).quiet());
        assertEquals(List.of(), names(nodeA.folder().resolve(FileKourierNode.DEAD_LETTER_FOLDER)));
        assertEquals(List.of(), names(nodeB.folder().resolve(FileKourierNode.DEAD_LETTER_FOLDER)));

        // The kernel on node B saw the bundles of both nodes in one round.
        List<Commit> commits = nodeB.commits(KOURIER).orElseThrow();
        assertEquals(2, TriageBench.by(commits, KERNEL).size());
        assertEquals(8, commits.size());
    }

    /**
     * A delivery that is lost on the way is sent again by the failsafe, byte for byte, five
     * minutes after it was sent and not before, and the flow then completes.
     */
    @Test
    void aLostDeliveryIsSentAgainAfterFiveMinutesAndTheFlowCompletes() throws Exception {
        bench = new TriageBench(folder, true, HOP_BUDGET);
        FileKourierNode nodeA = FileKourierNode.open(bench.folderA, bench.registry);
        FileKourierNode nodeB = FileKourierNode.open(bench.folderB, bench.registry);
        TwoNodes nodes = new TwoNodes(nodeA, runnerA(nodeA), nodeB, runnerB(nodeB));
        Path inboxB = FileKourierTransport.folder(bench.locatorB);

        PassReport sent = nodes.runnerA().runOnce(T0);
        assertEquals(List.of(), sent.failures());
        assertEquals(1, sent.deliveries().size());
        assertEquals(bench.locatorB, sent.deliveries().getFirst().locator());
        assertEquals(1, sent.deliveries().getFirst().attempt());
        List<String> delivered = names(inboxB);
        assertEquals(1, delivered.size());
        byte[] first = Files.readAllBytes(inboxB.resolve(delivered.getFirst()));
        // The delivery is lost before node B reads it.
        Files.delete(inboxB.resolve(delivered.getFirst()));

        for (Duration wait : List.of(Duration.ZERO, Duration.ofMinutes(1), Duration.ofSeconds(299))) {
            PassReport early = nodes.runnerA().runOnce(T0.plus(wait));
            assertEquals(List.of(), early.resends());
            assertEquals(List.of(), early.deliveries());
            assertTrue(early.quiet());
            assertEquals(List.of(), names(inboxB), "nothing is sent again before five minutes");
        }

        PassReport resent = nodes.runnerA().runOnce(T0.plus(Duration.ofMinutes(5)));
        assertEquals(List.of(), resent.failures());
        assertEquals(1, resent.resends().size());
        assertEquals(2, resent.resends().getFirst().attempt());
        assertEquals(bench.locatorB, resent.resends().getFirst().locator());
        assertEquals(sent.deliveries().getFirst().head(), resent.resends().getFirst().head());
        assertFalse(resent.quiet());
        assertEquals(delivered, names(inboxB));
        assertArrayEquals(first, Files.readAllBytes(inboxB.resolve(delivered.getFirst())));
        assertEquals(2, nodeA.commits(KOURIER).orElseThrow().size(), "a resend writes no commit");

        List<PassReport> reports = alternate(nodes, T0.plus(Duration.ofMinutes(5)).plusSeconds(10), 12);
        for (PassReport report : reports) {
            assertEquals(List.of(), report.failures());
            assertEquals(List.of(), report.resends());
        }
        assertBothNodesAgree(nodes);
    }

    /**
     * A runner started again on a node sends once more, in its first pass, each kourier that
     * waits for an answer from another node, because the failsafe's memory did not survive.
     */
    @Test
    void aRestartedRunnerDeliversAgainWhatWaitsForAnAnswer() throws Exception {
        bench = new TriageBench(folder, true, HOP_BUDGET);
        FileKourierNode nodeA = FileKourierNode.open(bench.folderA, bench.registry);
        FileKourierNode nodeB = FileKourierNode.open(bench.folderB, bench.registry);
        Path inboxB = FileKourierTransport.folder(bench.locatorB);

        PassReport sent = runnerA(nodeA).runOnce(T0);
        assertEquals(1, sent.deliveries().size());
        List<String> delivered = names(inboxB);
        byte[] first = Files.readAllBytes(inboxB.resolve(delivered.getFirst()));
        // The delivery is lost, and node A's runner stops before the failsafe resends it.
        Files.delete(inboxB.resolve(delivered.getFirst()));

        FileKourierNode reopened = FileKourierNode.open(bench.folderA, bench.registry);
        StationRunner restarted = runnerA(reopened);
        PassReport recovered = restarted.runOnce(T0.plusSeconds(30));
        assertEquals(List.of(), recovered.failures());
        assertEquals(List.of(), recovered.contributions());
        assertEquals(1, recovered.deliveries().size());
        assertEquals(1, recovered.deliveries().getFirst().attempt());
        assertEquals(sent.deliveries().getFirst().head(), recovered.deliveries().getFirst().head());
        assertEquals(delivered, names(inboxB));
        assertArrayEquals(first, Files.readAllBytes(inboxB.resolve(delivered.getFirst())));

        PassReport next = restarted.runOnce(T0.plusSeconds(40));
        assertEquals(List.of(), next.deliveries(), "only the first pass delivers again");
        assertEquals(List.of(), next.resends());

        TwoNodes nodes = new TwoNodes(reopened, restarted, nodeB, runnerB(nodeB));
        for (PassReport report : alternate(nodes, T0.plusSeconds(50), 12)) {
            assertEquals(List.of(), report.failures());
        }
        assertBothNodesAgree(nodes);
    }

    /**
     * A first delivery that the transport cannot make, because node B's delivery folder does not
     * exist yet, is reported and sent again on the failsafe's schedule: not before five minutes,
     * and at five minutes as attempt 2.
     */
    @Test
    void aDeliveryTheTransportCannotMakeIsReportedAndSentAgainOnTheSchedule() throws Exception {
        bench = new TriageBench(folder, true, HOP_BUDGET);
        FileKourierNode nodeA = FileKourierNode.open(bench.folderA, bench.registry);
        StationRunner runnerA = runnerA(nodeA);
        assertFalse(Files.exists(bench.folderB));

        RunReport failed = runnerA.runUntilQuiet(T0, 10);
        assertTrue(failed.quiet(), "a failed delivery is not tried twice at one time");
        assertEquals(2, failed.passes().size());
        assertEquals(1, failed.failures().size());
        PassReport.Failure failure = failed.failures().getFirst();
        assertEquals(Stage.DELIVERY, failure.stage());
        assertEquals(Optional.of(KOURIER), failure.kourier());
        assertTrue(failure.message().startsWith(bench.locatorB), failure.message());
        assertEquals(List.of(), failed.passes().getFirst().deliveries());

        FileKourierNode nodeB = FileKourierNode.open(bench.folderB, bench.registry);
        TwoNodes nodes = new TwoNodes(nodeA, runnerA, nodeB, runnerB(nodeB));
        PassReport early = runnerA.runOnce(T0.plus(Duration.ofMinutes(5)).minusSeconds(1));
        assertEquals(List.of(), early.failures());
        assertEquals(List.of(), early.deliveries());
        assertEquals(List.of(), early.resends());
        assertEquals(0, names(FileKourierTransport.folder(bench.locatorB)).size());

        PassReport retried = runnerA.runOnce(T0.plus(Duration.ofMinutes(5)));
        assertEquals(List.of(), retried.failures());
        assertEquals(List.of(), retried.deliveries());
        assertEquals(1, retried.resends().size());
        assertEquals(2, retried.resends().getFirst().attempt());
        assertEquals(1, names(FileKourierTransport.folder(bench.locatorB)).size());

        List<PassReport> reports = alternate(nodes, T0.plus(Duration.ofMinutes(5)).plusSeconds(10), 12);
        for (PassReport report : reports) {
            assertEquals(List.of(), report.failures());
            assertEquals(List.of(), report.resends());
        }
        assertBothNodesAgree(nodes);
    }

    /** A station that always throws. */
    private static final class ThrowingStation implements Station {
        private static final UUID ID = Ids.t5(Ids.STARTER_SET, "Station runner test station that always fails");
        private int shown;

        @Override
        public UUID station() {
            return ID;
        }

        @Override
        public Optional<Commit> contribute(List<Commit> commits) {
            shown++;
            throw new IllegalStateException("This station always fails.");
        }
    }

    /** A station that throws is reported, and the other stations still contribute. */
    @Test
    void aStationThatThrowsIsReportedAndTheOthersStillContribute() throws Exception {
        bench = new TriageBench(folder, false, HOP_BUDGET);
        FileKourierNode node = FileKourierNode.open(bench.folderA, bench.registry);
        ThrowingStation throwing = new ThrowingStation();
        StationRunner runner = StationRunner.on(node, bench.registry)
                .launcher(MAIL_ADAPTER, bench.launcher(node))
                .launcher(MAIL_ADAPTER, now -> {
                    throw new IOException("This launcher always fails.");
                })
                .station(Phase.CONTRIBUTE, throwing)
                .station(Phase.CONTRIBUTE, bench.scoring)
                .station(Phase.CONTRIBUTE, bench.language)
                .station(Phase.CLOSE, bench.kernel)
                .station(Phase.EFFECT, bench.effector)
                .transport(bench.transport)
                .build();

        PassReport pass = runner.runOnce(T0);
        assertEquals(List.of(
                        new PassReport.Failure(Stage.LAUNCH, Optional.of(MAIL_ADAPTER), Optional.empty(),
                                "This launcher always fails."),
                        new PassReport.Failure(Stage.STATION, Optional.of(ThrowingStation.ID), Optional.of(KOURIER),
                                "This station always fails.")),
                pass.failures());
        assertEquals(List.of(SCORING, LANGUAGE),
                pass.contributions().stream().map(PassReport.Contribution::station).toList());
        assertEquals(3, node.commits(KOURIER).orElseThrow().size());

        RunReport rest = runner.runUntilQuiet(T0, 10);
        assertTrue(rest.quiet());
        assertNotNull(TriageBench.roundClose(node.commits(KOURIER).orElseThrow(), 1),
                "the round still closes over the other stations' bundles");
        assertEquals(1 + rest.passes().size(), throwing.shown, "the station is shown the kourier in every pass");
        for (PassReport.Failure failure : rest.failures()) {
            assertTrue(failure.stage() == Stage.STATION || failure.stage() == Stage.LAUNCH);
        }
    }

    /** A commit the node refuses is reported, not thrown, and the node keeps what it had. */
    @Test
    void aCommitTheNodeRefusesIsReported() throws Exception {
        bench = new TriageBench(folder, false, HOP_BUDGET);
        FileKourierNode node = FileKourierNode.open(bench.folderA, bench.registry);
        // A real scoring station whose key the node's registry does not trust.
        FileKeyVault other = new FileKeyVault(folder.resolve("other-vault"));
        other.enroll(SCORING);
        Station untrusted = ScoringStation.of(other, SCORING, ScoringHistory.empty());
        StationRunner runner = StationRunner.on(node, bench.registry)
                .launcher(MAIL_ADAPTER, bench.launcher(node))
                .station(Phase.CONTRIBUTE, untrusted)
                .station(Phase.CONTRIBUTE, bench.language)
                .build();

        PassReport pass = runner.runOnce(T0);
        assertEquals(1, pass.failures().size());
        assertEquals(Stage.ACCEPT, pass.failures().getFirst().stage());
        assertEquals(Optional.of(SCORING), pass.failures().getFirst().station());
        assertEquals(Optional.of(KOURIER), pass.failures().getFirst().kourier());
        assertEquals(List.of(LANGUAGE), pass.contributions().stream().map(PassReport.Contribution::station).toList());
        List<Commit> commits = node.commits(KOURIER).orElseThrow();
        assertEquals(2, commits.size());
        assertEquals(List.of(), TriageBench.by(commits, SCORING));
    }

    /**
     * The curator retracts every assertion: the kernel closes the thread unsettled, the effector
     * does nothing, the mail server is untouched and the runner goes quiet.
     */
    @Test
    void theCuratorsRetractionClosesTheThreadAndNoMailIsChanged() throws Exception {
        bench = new TriageBench(folder, false, HOP_BUDGET);
        FileKourierNode node = FileKourierNode.open(bench.folderA, bench.registry);
        StationRunner runner = bench.allOn(node).build();
        List<LocalMailServer.Held> inboxAtStart = bench.mail.held("INBOX");
        assertTrue(runner.runUntilQuiet(T0, 10).quiet());
        List<Commit> surfaced = node.commits(KOURIER).orElseThrow();

        Commit retracted = bench.retraction(surfaced);
        assertEquals(2, retracted.records().size(), "one retraction for each station's assertion");
        bench.deliver(bench.locatorA, KourierFile.merge(surfaced, List.of(retracted)));
        RunReport run = runner.runUntilQuiet(T0.plus(Duration.ofHours(3)), 10);

        assertTrue(run.quiet());
        assertEquals(List.of(), run.failures());
        List<PassReport.Contribution> written = new ArrayList<>();
        for (PassReport pass : run.passes()) {
            written.addAll(pass.contributions());
        }
        assertEquals(List.of(Phase.CLOSE), written.stream().map(PassReport.Contribution::phase).toList());
        List<Commit> ended = node.commits(KOURIER).orElseThrow();
        assertEquals(surfaced.size() + 2, ended.size());
        KourierFile.verify(ended, bench.registry);
        assertEquals(1, KourierFile.heads(ended).size());
        KourierView view = KourierView.of(ended);
        KourierView.Entry closeTwo = TriageBench.roundClose(ended, 2);
        assertEquals(KourierTerm.CLOSE_THREAD.id(), concept(closeTwo, KourierPattern.ROUND_CLOSE, "Routing decision"));
        assertEquals(List.of(retracted.id()),
                TriageBench.uuids(closeTwo.field(KourierPattern.ROUND_CLOSE, "Cast bundles")));
        assertEquals(List.of(), TriageBench.uuids(closeTwo.field(KourierPattern.ROUND_CLOSE, "Side-logged bundles")));
        KourierView.Entry disposition = view.latest(KourierPattern.KOURIER_DISPOSITION).getFirst();
        assertEquals(KourierTerm.THREAD_CLOSED_UNSETTLED.id(),
                concept(disposition, KourierPattern.KOURIER_DISPOSITION, "Thread outcome"));
        assertEquals(KourierTerm.NO_DISPOSITION_CHOSEN.id(),
                concept(disposition, KourierPattern.KOURIER_DISPOSITION, "Chosen disposition"));
        assertEquals(List.of(), view.outstandingRequests());
        assertEquals(List.of(), view.latest(KourierPattern.EFFECT_RECORD));
        assertEquals(List.of(), TriageBench.by(ended, EFFECTOR));
        assertFalse(node.isSetAside(KOURIER));
        assertEquals(inboxAtStart, bench.mail.held("INBOX"), "no flag is set");
        assertEquals(List.of(), bench.mail.held("Drafts"));
        assertEquals(1, bench.api.requests().size(), "the model is not asked again");

        RunReport later = runner.runUntilQuiet(T0.plus(Duration.ofDays(1)), 10);
        assertTrue(later.quiet());
        assertEquals(1, later.passes().size());
        assertEquals(ended, node.commits(KOURIER).orElseThrow());
        assertEquals(inboxAtStart, bench.mail.held("INBOX"));
    }

    /** With a hop budget too small to finish, the runner goes quiet and the node sets the kourier aside. */
    @Test
    void aSpentHopBudgetLeavesTheRunnerQuietAndTheKourierSetAside() throws Exception {
        bench = new TriageBench(folder, false, 2L);
        FileKourierNode node = FileKourierNode.open(bench.folderA, bench.registry);
        StationRunner runner = bench.allOn(node).build();
        List<LocalMailServer.Held> inboxAtStart = bench.mail.held("INBOX");

        RunReport run = runner.runUntilQuiet(T0, 10);
        assertTrue(run.quiet());
        assertEquals(List.of(), run.failures());
        assertTrue(node.isSetAside(KOURIER));
        assertEquals(List.of(KOURIER), node.setAside());
        List<Commit> commits = node.commits(KOURIER).orElseThrow();
        assertEquals(3, commits.size(), "no station writes a commit past the budget");
        assertEquals(List.of(), TriageBench.by(commits, KERNEL), "the kernel closes no round past the budget");
        assertEquals(List.of(), TriageBench.by(commits, EFFECTOR));
        assertEquals(inboxAtStart, bench.mail.held("INBOX"));
        assertEquals(List.of(), bench.mail.held("Drafts"));

        RunReport later = runner.runUntilQuiet(T0.plus(Duration.ofDays(1)), 10);
        assertTrue(later.quiet());
        assertEquals(1, later.passes().size());
        assertEquals(commits, node.commits(KOURIER).orElseThrow());
    }

    /** A run stops at the most passes it is allowed and says that it was not quiet. */
    @Test
    void aRunStopsAtItsPassLimit() throws Exception {
        bench = new TriageBench(folder, false, HOP_BUDGET);
        FileKourierNode node = FileKourierNode.open(bench.folderA, bench.registry);
        StationRunner runner = bench.allOn(node).build();

        RunReport run = runner.runUntilQuiet(T0, 2);
        assertFalse(run.quiet());
        assertEquals(2, run.passes().size());
        assertNull(TriageBench.roundClose(node.commits(KOURIER).orElseThrow(), 1));
        assertTrue(runner.runUntilQuiet(T0, 10).quiet());
        assertNotNull(TriageBench.roundClose(node.commits(KOURIER).orElseThrow(), 1));
    }

    /** The optional loop makes passes on its own thread until it is closed. */
    @Test
    void theLoopMakesPassesUntilItIsClosed() throws Exception {
        bench = new TriageBench(folder, false, HOP_BUDGET);
        FileKourierNode node = FileKourierNode.open(bench.folderA, bench.registry);
        StationRunner runner = bench.allOn(node).build();
        List<PassReport> reports = new CopyOnWriteArrayList<>();
        CountDownLatch surfaced = new CountDownLatch(1);
        int passes;
        try (RunnerLoop loop = new RunnerLoop(runner, Clock.systemUTC(), Duration.ofMillis(5), report -> {
            reports.add(report);
            if (report.quiet() && reports.size() > 1) {
                surfaced.countDown();
            }
        })) {
            loop.start();
            loop.start();
            assertTrue(surfaced.await(60, TimeUnit.SECONDS));
            loop.close();
            passes = reports.size();
            assertEquals(Optional.empty(), loop.lastError());
        }
        assertTrue(passes >= 4, "three busy passes and a quiet one");
        assertNotNull(TriageBench.roundClose(node.commits(KOURIER).orElseThrow(), 1));
        assertEquals(passes, reports.size(), "no pass begins after the loop is closed");
        for (int i = 1; i < passes; i++) {
            assertFalse(reports.get(i).now().isBefore(reports.get(i - 1).now()));
        }
    }
}
