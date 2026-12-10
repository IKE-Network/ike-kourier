package network.ike.kourier.replay;

import network.ike.kourier.Commit;
import network.ike.kourier.KourierException;
import network.ike.kourier.KourierFile;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.api.ReplayHarness.Difference;
import network.ike.kourier.api.Service;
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
 * Replays the golden settled kourier, read from its committed file, against services that write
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

    private static Commit by(List<Commit> commits, String serviceName) {
        UUID service = GoldenKouriers.service(serviceName);
        for (Commit commit : commits) {
            if (commit.author().equals(service)) {
                return commit;
            }
        }
        throw new IllegalStateException("No commit by " + serviceName);
    }

    private static List<UUID> ids(List<Commit> commits) {
        List<UUID> ids = new ArrayList<>();
        for (Commit commit : commits) {
            ids.add(commit.id());
        }
        return ids;
    }

    /** The reproducing services with one of them replaced by a service of the same identity. */
    private static List<Service> with(Service replacement) {
        List<Service> services = new ArrayList<>();
        for (Service service : ReplayServices.reproducing()) {
            services.add(service.service().equals(replacement.service()) ? replacement : service);
        }
        return services;
    }

    @Test
    void theReproducingServicesReplayTheSettledKourierWithoutADifference() {
        List<Commit> recorded = recorded();
        assertEquals(6, recorded.size());
        assertEquals(List.of(), harness.replay(recorded, ReplayServices.reproducing()));
        assertEquals(List.of(), harness.unreplayed(recorded, ReplayServices.reproducing()));
    }

    @Test
    void theReproducingServicesWriteTheRecordedCommitsByteForByte() {
        List<Commit> recorded = recorded();
        List<Commit> replayed = new ArrayList<>();
        replayed.add(recorded.get(LAUNCH));
        for (Commit commit : recorded.subList(1, recorded.size())) {
            for (Service service : ReplayServices.reproducing()) {
                if (service.service().equals(commit.author())) {
                    replayed.add(service.contribute(KourierReplay.shown(recorded, commit)).orElseThrow());
                }
            }
        }
        assertArrayEquals(KourierFile.bytes(recorded), KourierFile.bytes(replayed));
    }

    @Test
    void aServiceThatWritesTheSameRecordsAtAnotherTimeIsReported() {
        List<Commit> recorded = recorded();
        List<Difference> differences = harness.replay(recorded, with(new ReplayServices.Kernel(5L)));
        assertEquals(2, differences.size());
        for (Difference difference : differences) {
            assertEquals(GoldenKouriers.service("Golden kernel"), difference.recorded().author());
            assertNotNull(difference.replayed());
            assertEquals(difference.recorded().priors(), difference.replayed().priors());
            assertEquals(difference.recorded().time() + 5, difference.replayed().time());
            assertFalse(java.util.Arrays.equals(difference.recorded().hash(), difference.replayed().hash()));
        }
    }

    @Test
    void aServiceThatChangesOneFieldIsReportedForItsCommitAndNoOther() {
        List<Commit> recorded = recorded();
        Commit scored = by(recorded, "Golden scoring service");
        List<Difference> differences = harness.replay(recorded, with(new ReplayServices.Scoring(0.42f)));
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
                with(new ReplayServices.Language("The message is a newsletter.")));
        assertEquals(1, differences.size());
        assertSame(by(recorded, "Golden language service"), differences.getFirst().recorded());
        assertEquals(List.of(), harness.replay(recorded, with(new ReplayServices.Language(GoldenKouriers.GROUNDS))));
    }

    @Test
    void theReplayGoesOnAlongTheRecordedChainAfterADifference() {
        List<Commit> recorded = recorded();
        List<Service> services = new ArrayList<>(with(new ReplayServices.Scoring(0.42f)));
        Service curator = new ReplayServices.Curator(KourierTerm.ARCHIVE_MAIL.id(),
                Instant.parse("2026-12-07T16:05:00Z"));
        services.replaceAll(service -> service.service().equals(curator.service()) ? curator : service);
        ReplayServices.Recording kernel = new ReplayServices.Recording(new ReplayServices.Kernel());
        services.replaceAll(service -> service.service().equals(kernel.service()) ? kernel : service);

        List<Difference> differences = harness.replay(recorded, services);

        assertEquals(2, differences.size());
        assertSame(by(recorded, "Golden scoring service"), differences.get(0).recorded());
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
    void eachServiceSeesOnlyThePriorCommitsAndTheirAncestors() {
        List<Commit> recorded = recorded();
        List<ReplayServices.Recording> services = new ArrayList<>();
        for (Service service : ReplayServices.reproducing()) {
            services.add(new ReplayServices.Recording(service));
        }
        assertEquals(List.of(), harness.replay(recorded, List.copyOf(services)));

        UUID launch = recorded.get(LAUNCH).id();
        List<UUID> midRound = ids(recorded.subList(0, ROUND_ONE));
        List<UUID> afterRoundOne = ids(recorded.subList(0, RATIFIED));
        List<UUID> afterRatification = ids(recorded.subList(0, ROUND_TWO));
        for (ReplayServices.Recording service : services) {
            List<List<UUID>> shown = new ArrayList<>();
            for (List<Commit> call : service.shown()) {
                shown.add(ids(call));
            }
            if (service.service().equals(GoldenKouriers.service("Golden scoring service"))
                    || service.service().equals(GoldenKouriers.service("Golden language service"))) {
                assertEquals(List.of(List.of(launch)), shown);
            } else if (service.service().equals(GoldenKouriers.service("Golden kernel"))) {
                assertEquals(List.of(midRound, afterRatification), shown);
            } else {
                assertEquals(GoldenKouriers.service("Golden curator"), service.service());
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
        assertEquals(List.of(), harness.replay(reversed, ReplayServices.reproducing()));
        List<Difference> differences = harness.replay(reversed, with(new ReplayServices.Scoring(0.42f)));
        assertEquals(1, differences.size());
        assertEquals(by(reversed, "Golden scoring service").id(), differences.getFirst().recorded().id());
    }

    @Test
    void aServiceThatReturnsNoCommitIsADifferenceWithoutAReplayedCommit() {
        List<Commit> recorded = recorded();
        Service silent = new Service() {
            @Override
            public UUID service() {
                return GoldenKouriers.service("Golden kernel");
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
        Service adapter = new Service() {
            @Override
            public UUID service() {
                return GoldenKouriers.service("Golden mail adapter");
            }

            @Override
            public Optional<Commit> contribute(List<Commit> commits) {
                throw new IllegalStateException("The launch commit is not replayed.");
            }
        };
        List<Service> services = new ArrayList<>(ReplayServices.reproducing());
        services.add(adapter);
        assertEquals(List.of(), harness.replay(recorded, services));
        assertEquals(List.of(), harness.replay(recorded.subList(0, 1), services));
        assertEquals(List.of(), harness.replay(List.of(), services));
    }

    @Test
    void aCommitWhoseServiceIsNotGivenIsNamedAsUnreplayed() {
        List<Commit> recorded = recorded();
        List<Service> services = new ArrayList<>(ReplayServices.reproducing());
        services.removeIf(service -> service.service().equals(GoldenKouriers.service("Golden curator")));
        assertEquals(List.of(), harness.replay(recorded, services));
        assertEquals(List.of(recorded.get(RATIFIED)), harness.unreplayed(recorded, services));
        assertEquals(recorded.subList(1, 6), harness.unreplayed(recorded, List.of()));
    }

    @Test
    void twoServicesWithOneIdentityAreRefused() {
        List<Service> services = new ArrayList<>(ReplayServices.reproducing());
        services.add(new ReplayServices.Scoring(0.42f));
        assertThrows(KourierException.class, () -> harness.replay(recorded(), services));
        assertThrows(KourierException.class, () -> harness.unreplayed(recorded(), services));
    }

    @Test
    void aRecordedKourierWithAMissingPriorCommitIsRefused() {
        List<Commit> recorded = recorded();
        List<Commit> broken = new ArrayList<>(recorded);
        broken.remove(ROUND_ONE);
        assertThrows(KourierException.class, () -> harness.replay(broken, ReplayServices.reproducing()));
        assertThrows(KourierException.class, () -> KourierReplay.shown(broken, recorded.get(ROUND_TWO)));
    }
}
