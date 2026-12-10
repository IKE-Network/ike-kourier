package network.ike.kourier.replay;

import network.ike.kourier.Commit;
import network.ike.kourier.KourierException;
import network.ike.kourier.KourierFile;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.api.ReplayHarness.Difference;
import network.ike.kourier.api.Station;
import network.ike.kourier.golden.GoldenKouriers;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Replays the golden settled kourier, read from its committed file, against stations that write
 * its bundles again and against variants that change one field.
 */
class KourierReplayTest {

    private static final int LAUNCH = 0;
    private static final int ROUND_ONE = 3;
    private static final int RATIFIED = 4;
    private static final int ROUND_TWO = 5;

    private final KourierReplay harness = new KourierReplay();

    /** The settled kourier as recorded in the golden file: six commits in canonical order. */
    private static List<Commit> recorded() {
        try {
            return KourierFile.read(Files.readAllBytes(Path.of("golden", "mail-settled.kourier.pb")));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Commit by(List<Commit> commits, String stationName) {
        UUID station = GoldenKouriers.station(stationName);
        for (Commit commit : commits) {
            if (commit.author().equals(station)) {
                return commit;
            }
        }
        throw new IllegalStateException("No commit by " + stationName);
    }

    private static List<UUID> ids(List<Commit> commits) {
        List<UUID> ids = new ArrayList<>();
        for (Commit commit : commits) {
            ids.add(commit.id());
        }
        return ids;
    }

    /** The reproducing stations with one of them replaced by a station of the same identity. */
    private static List<Station> with(Station replacement) {
        List<Station> stations = new ArrayList<>();
        for (Station station : ReplayStations.reproducing()) {
            stations.add(station.station().equals(replacement.station()) ? replacement : station);
        }
        return stations;
    }

    @Test
    void theReproducingStationsReplayTheSettledKourierWithoutADifference() {
        List<Commit> recorded = recorded();
        assertEquals(6, recorded.size());
        assertEquals(List.of(), harness.replay(recorded, ReplayStations.reproducing()));
        assertEquals(List.of(), harness.unreplayed(recorded, ReplayStations.reproducing()));
    }

    @Test
    void theReproducingStationsWriteTheRecordedCommitsByteForByte() {
        List<Commit> recorded = recorded();
        List<Commit> replayed = new ArrayList<>();
        replayed.add(recorded.get(LAUNCH));
        for (Commit commit : recorded.subList(1, recorded.size())) {
            for (Station station : ReplayStations.reproducing()) {
                if (station.station().equals(commit.author())) {
                    replayed.add(station.contribute(KourierReplay.shown(recorded, commit)).orElseThrow());
                }
            }
        }
        assertArrayEquals(KourierFile.bytes(recorded), KourierFile.bytes(replayed));
    }

    @Test
    void aStationThatWritesTheSameRecordsAtAnotherTimeIsReported() {
        List<Commit> recorded = recorded();
        List<Difference> differences = harness.replay(recorded, with(new ReplayStations.Kernel(5L)));
        assertEquals(2, differences.size());
        for (Difference difference : differences) {
            assertEquals(GoldenKouriers.station("Golden kernel"), difference.recorded().author());
            assertNotNull(difference.replayed());
            assertEquals(difference.recorded().priors(), difference.replayed().priors());
            assertEquals(difference.recorded().time() + 5, difference.replayed().time());
            assertFalse(java.util.Arrays.equals(difference.recorded().hash(), difference.replayed().hash()));
        }
    }

    @Test
    void aStationThatChangesOneFieldIsReportedForItsCommitAndNoOther() {
        List<Commit> recorded = recorded();
        Commit scored = by(recorded, "Golden scoring station");
        List<Difference> differences = harness.replay(recorded, with(new ReplayStations.Scoring(0.42f)));
        assertEquals(1, differences.size());
        assertSame(scored, differences.getFirst().recorded());
        Commit replayed = differences.getFirst().replayed();
        assertNotNull(replayed);
        assertEquals(scored.author(), replayed.author());
        assertEquals(scored.priors(), replayed.priors());
        assertEquals(scored.records().size(), replayed.records().size());
        assertFalse(java.util.Arrays.equals(scored.contentHash(), replayed.contentHash()));
    }

    @Test
    void changedGroundsTextIsADifferenceAndTheSameTextIsNot() {
        List<Commit> recorded = recorded();
        List<Difference> differences = harness.replay(recorded,
                with(new ReplayStations.Language("The message is a newsletter.")));
        assertEquals(1, differences.size());
        assertSame(by(recorded, "Golden language station"), differences.getFirst().recorded());
        assertEquals(List.of(), harness.replay(recorded, with(new ReplayStations.Language(GoldenKouriers.GROUNDS))));
    }

    @Test
    void theReplayGoesOnAlongTheRecordedChainAfterADifference() {
        List<Commit> recorded = recorded();
        List<Station> stations = new ArrayList<>(with(new ReplayStations.Scoring(0.42f)));
        Station curator = new ReplayStations.Curator(KourierTerm.ARCHIVE_MAIL.id(),
                Instant.parse("2026-12-07T16:05:00Z"));
        stations.replaceAll(station -> station.station().equals(curator.station()) ? curator : station);
        ReplayStations.Recording kernel = new ReplayStations.Recording(new ReplayStations.Kernel());
        stations.replaceAll(station -> station.station().equals(kernel.station()) ? kernel : station);

        List<Difference> differences = harness.replay(recorded, stations);

        assertEquals(2, differences.size());
        assertSame(by(recorded, "Golden scoring station"), differences.get(0).recorded());
        assertSame(recorded.get(RATIFIED), differences.get(1).recorded());
        assertEquals(List.of(ids(recorded.subList(0, ROUND_ONE)), ids(recorded.subList(0, ROUND_TWO))),
                List.of(ids(kernel.shown().get(0)), ids(kernel.shown().get(1))));
        for (List<Commit> shown : kernel.shown()) {
            for (Commit commit : shown) {
                assertTrue(recorded.contains(commit));
            }
        }
    }

    @Test
    void eachStationSeesOnlyThePriorCommitsAndTheirAncestors() {
        List<Commit> recorded = recorded();
        List<ReplayStations.Recording> stations = new ArrayList<>();
        for (Station station : ReplayStations.reproducing()) {
            stations.add(new ReplayStations.Recording(station));
        }
        assertEquals(List.of(), harness.replay(recorded, List.copyOf(stations)));

        UUID launch = recorded.get(LAUNCH).id();
        List<UUID> midRound = ids(recorded.subList(0, ROUND_ONE));
        List<UUID> afterRoundOne = ids(recorded.subList(0, RATIFIED));
        List<UUID> afterRatification = ids(recorded.subList(0, ROUND_TWO));
        for (ReplayStations.Recording station : stations) {
            List<List<UUID>> shown = new ArrayList<>();
            for (List<Commit> call : station.shown()) {
                shown.add(ids(call));
            }
            if (station.station().equals(GoldenKouriers.station("Golden scoring station"))
                    || station.station().equals(GoldenKouriers.station("Golden language station"))) {
                assertEquals(List.of(List.of(launch)), shown);
            } else if (station.station().equals(GoldenKouriers.station("Golden kernel"))) {
                assertEquals(List.of(midRound, afterRatification), shown);
            } else {
                assertEquals(GoldenKouriers.station("Golden curator"), station.station());
                assertEquals(List.of(afterRoundOne), shown);
            }
        }
    }

    @Test
    void theCommitsShownAreThePriorCommitsWithTheirAncestorsInCanonicalOrder() {
        List<Commit> recorded = recorded();
        List<Commit> reversed = new ArrayList<>(recorded.reversed());
        for (Commit commit : recorded) {
            List<Commit> shown = KourierReplay.shown(reversed, commit);
            assertEquals(KourierFile.order(shown), shown);
            assertFalse(shown.contains(commit));
            assertEquals(commit.priors(), ids(KourierFile.heads(shown)));
            for (Commit ancestor : shown) {
                assertTrue(ids(shown).containsAll(ancestor.priors()));
            }
        }
        assertEquals(List.of(), KourierReplay.shown(recorded, recorded.get(LAUNCH)));
    }

    @Test
    void recordedCommitsInAnyOrderReplayTheSame() {
        List<Commit> reversed = new ArrayList<>(recorded().reversed());
        assertEquals(List.of(), harness.replay(reversed, ReplayStations.reproducing()));
        List<Difference> differences = harness.replay(reversed, with(new ReplayStations.Scoring(0.42f)));
        assertEquals(1, differences.size());
        assertEquals(by(reversed, "Golden scoring station").id(), differences.getFirst().recorded().id());
    }

    @Test
    void aStationThatReturnsNoCommitIsADifferenceWithoutAReplayedCommit() {
        List<Commit> recorded = recorded();
        Station silent = new Station() {
            @Override
            public UUID station() {
                return GoldenKouriers.station("Golden kernel");
            }

            @Override
            public Optional<Commit> contribute(List<Commit> commits) {
                return Optional.empty();
            }
        };
        List<Difference> differences = harness.replay(recorded, with(silent));
        assertEquals(2, differences.size());
        assertSame(recorded.get(ROUND_ONE), differences.get(0).recorded());
        assertSame(recorded.get(ROUND_TWO), differences.get(1).recorded());
        assertNull(differences.get(0).replayed());
        assertNull(differences.get(1).replayed());
    }

    @Test
    void theLaunchCommitIsTakenAsRecorded() {
        List<Commit> recorded = recorded();
        Station adapter = new Station() {
            @Override
            public UUID station() {
                return GoldenKouriers.station("Golden mail adapter");
            }

            @Override
            public Optional<Commit> contribute(List<Commit> commits) {
                throw new IllegalStateException("The launch commit is not replayed.");
            }
        };
        List<Station> stations = new ArrayList<>(ReplayStations.reproducing());
        stations.add(adapter);
        assertEquals(List.of(), harness.replay(recorded, stations));
        assertEquals(List.of(), harness.replay(recorded.subList(0, 1), stations));
        assertEquals(List.of(), harness.replay(List.of(), stations));
    }

    @Test
    void aCommitWhoseStationIsNotGivenIsNamedAsUnreplayed() {
        List<Commit> recorded = recorded();
        List<Station> stations = new ArrayList<>(ReplayStations.reproducing());
        stations.removeIf(station -> station.station().equals(GoldenKouriers.station("Golden curator")));
        assertEquals(List.of(), harness.replay(recorded, stations));
        assertEquals(List.of(recorded.get(RATIFIED)), harness.unreplayed(recorded, stations));
        assertEquals(recorded.subList(1, 6), harness.unreplayed(recorded, List.of()));
    }

    @Test
    void twoStationsWithOneIdentityAreRefused() {
        List<Station> stations = new ArrayList<>(ReplayStations.reproducing());
        stations.add(new ReplayStations.Scoring(0.42f));
        assertThrows(KourierException.class, () -> harness.replay(recorded(), stations));
        assertThrows(KourierException.class, () -> harness.unreplayed(recorded(), stations));
    }

    @Test
    void aRecordedKourierWithAMissingPriorCommitIsRefused() {
        List<Commit> recorded = recorded();
        List<Commit> broken = new ArrayList<>(recorded);
        broken.remove(ROUND_ONE);
        assertThrows(KourierException.class, () -> harness.replay(broken, ReplayStations.reproducing()));
        assertThrows(KourierException.class, () -> KourierReplay.shown(broken, recorded.get(ROUND_TWO)));
    }
}
