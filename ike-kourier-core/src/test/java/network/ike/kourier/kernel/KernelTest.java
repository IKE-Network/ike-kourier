package network.ike.kourier.kernel;

import dev.ikm.tinkar.schema.Field;
import dev.ikm.tinkar.schema.PublicId;
import dev.ikm.tinkar.schema.SemanticChronology;
import dev.ikm.tinkar.schema.SemanticVersion;
import dev.ikm.tinkar.schema.TinkarMsg;
import network.ike.kourier.Commit;
import network.ike.kourier.CommitBuilder;
import network.ike.kourier.Ids;
import network.ike.kourier.KourierException;
import network.ike.kourier.KourierFile;
import network.ike.kourier.KourierPattern;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.KourierView;
import network.ike.kourier.MailKourier;
import network.ike.kourier.RegistryFile;
import network.ike.kourier.ServiceKey;
import network.ike.kourier.golden.GoldenKouriers;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs the kernel against the golden kouriers, read from their committed files, and against
 * kouriers with bundles that are not legal, built with the golden test keys.
 */
class KernelTest {

    private static final UUID MODULE = KourierTerm.KOURIER_MODULE.id();
    private static final UUID TOPIC = KourierTerm.MAIL_TRIAGE.id();
    private static final UUID CHOOSE = KourierTerm.CHOOSE_DISPOSITION.id();
    private static final UUID SURFACE = KourierTerm.SURFACE_TO_CURATOR.id();
    private static final UUID SETTLE = KourierTerm.SETTLE_THREAD.id();
    private static final KourierPattern RECOMMENDATION = KourierPattern.RECOMMENDATION;
    private static final KourierPattern ROUND_CLOSE = KourierPattern.ROUND_CLOSE;

    private static final String SCORING = "Golden scoring service";
    private static final String LANGUAGE = "Golden language service";
    private static final String CURATOR = "Golden curator";

    private final RegistryFile registry = RegistryFile.read(GoldenKouriers.registry(), UUID::equals);
    private final ServiceKey kernelKey = GoldenKouriers.key("Golden kernel");

    private static List<Commit> golden(String name) {
        try {
            return KourierFile.read(Files.readAllBytes(Path.of("golden", name + ".kourier.pb")));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private Kernel kernel(FixedPolicy policy) {
        return new Kernel(kernelKey, policy, registry);
    }

    private static FixedPolicy surface() {
        return new FixedPolicy(SURFACE, List.of());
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

    private static List<Commit> with(List<Commit> commits, Commit... more) {
        List<Commit> all = new ArrayList<>(commits);
        all.addAll(List.of(more));
        return KourierFile.order(all);
    }

    private static UUID recommendationId(ServiceKey key, UUID kourier, UUID target, KourierTerm move,
                                         KourierTerm value) {
        return MailKourier.recommendationId(kourier, key.service(), target, move.id(), CHOOSE, value.id());
    }

    /** One bundle with one Recommendation and no grounds, written after the given commits. */
    private static Commit move(ServiceKey key, long time, List<Commit> priors, UUID target, KourierTerm move,
                               KourierTerm value) {
        UUID kourier = priors.getFirst().kourier();
        return new CommitBuilder(kourier, key.service(), MODULE, time, priors)
                .semantic(recommendationId(key, kourier, target, move, value), RECOMMENDATION, target,
                        move.id(), CHOOSE, KourierTerm.CONCEPT_SELECTION.id(), value.id(),
                        KourierTerm.GROUND_NOT_APPLICABLE.id(), KourierTerm.AES_256_GCM_CIPHER.id(), new byte[0],
                        ids(priors), List.of())
                .seal(key);
    }

    private static List<UUID> uuids(Field idList) {
        List<UUID> ids = new ArrayList<>();
        for (PublicId id : idList.getPublicIds().getPublicIdsList()) {
            ids.add(Ids.uuid(id));
        }
        return ids;
    }

    /** The fields of the one Round close a kernel commit writes. */
    private static KourierView.Entry roundClose(List<Commit> kourier, Commit close) {
        for (KourierView.Entry entry : KourierView.of(kourier).latest(ROUND_CLOSE)) {
            if (entry.commit().equals(close.id())) {
                return entry;
            }
        }
        throw new IllegalStateException("The commit writes no Round close.");
    }

    private static void assertRoundClose(List<Commit> kourier, Commit close, long number, List<Commit> cast,
                                         List<Commit> sideLogged, UUID decision) {
        KourierView.Entry entry = roundClose(kourier, close);
        assertEquals(number, entry.field(ROUND_CLOSE, "Round number").getLong().getValue());
        assertEquals(ids(cast), uuids(entry.field(ROUND_CLOSE, "Cast bundles")));
        assertEquals(ids(sideLogged), uuids(entry.field(ROUND_CLOSE, "Side-logged bundles")));
        assertEquals(decision, Ids.uuid(entry.field(ROUND_CLOSE, "Routing decision").getPublicId()));
    }

    // ---- the golden closes ------------------------------------------------------------------

    @Test
    void aKourierGovernedByAnotherTurnPolicyIsNotClosed() {
        List<Commit> midRound = golden("mail-mid-round");
        network.ike.kourier.api.TurnPolicy other = new network.ike.kourier.api.TurnPolicy() {
            @Override
            public Routing route(List<Commit> commits, List<Commit> bundles) {
                return new Routing(SURFACE, List.of());
            }

            @Override
            public UUID policy() {
                return Ids.t5(GoldenKouriers.NAMESPACE, "Kernel test other policy");
            }
        };
        Kernel kernel = new Kernel(kernelKey, other, registry);

        assertTrue(kernel.contribute(midRound).isEmpty());
        assertTrue(kernel.round(midRound).isEmpty());
    }

    @Test
    void theRealTurnPolicyReplaysTheKernelsCommitsOfTheSettledKourierByteForByte() {
        List<Commit> settled = golden("mail-settled");
        try (network.ike.kourier.policy.EvreteTurnPolicy real = new network.ike.kourier.policy.EvreteTurnPolicy(
                java.util.Set.of(GoldenKouriers.service("Golden curator")))) {
            assertEquals(GoldenKouriers.POLICY, real.policy());
            Kernel kernel = new Kernel(kernelKey, real, registry);

            assertEquals(List.of(), new network.ike.kourier.replay.KourierReplay().replay(settled, List.of(kernel)));
            assertEquals(settled.get(3), kernel.contribute(settled.subList(0, 3)).orElseThrow());
            assertEquals(settled.get(5), kernel.contribute(settled.subList(0, 5)).orElseThrow());
        }
    }

    @Test
    void theCuratorsRetractionOfEveryAssertionClosesTheThreadUnsettled() {
        List<Commit> settled = golden("mail-settled");
        List<Commit> surfaced = settled.subList(0, 4);
        Commit close = settled.get(3);
        UUID kourier = close.kourier();
        ServiceKey curator = GoldenKouriers.key("Golden curator");
        CommitBuilder builder = new CommitBuilder(kourier, curator.service(), MODULE, close.time() + 60_000,
                List.of(close));
        for (KourierView.Entry assertion : KourierView.of(surfaced).latest(RECOMMENDATION)) {
            UUID value = Ids.uuid(assertion.field(RECOMMENDATION, "Recommended value").getPublicId());
            builder.semantic(MailKourier.recommendationId(kourier, curator.service(), assertion.semantic(),
                            KourierTerm.RETRACT_MOVE.id(), CHOOSE, value), RECOMMENDATION, assertion.semantic(),
                    KourierTerm.RETRACT_MOVE.id(), CHOOSE, KourierTerm.CONCEPT_SELECTION.id(), value,
                    KourierTerm.GROUND_NOT_APPLICABLE.id(), KourierTerm.AES_256_GCM_CIPHER.id(), new byte[0],
                    List.of(close.id()), List.of());
        }
        List<Commit> retracted = with(surfaced, builder.seal(curator));
        try (network.ike.kourier.policy.EvreteTurnPolicy real = new network.ike.kourier.policy.EvreteTurnPolicy(
                java.util.Set.of(curator.service()))) {
            Kernel kernel = new Kernel(kernelKey, real, registry);

            Commit closed = kernel.contribute(retracted).orElseThrow();

            List<Commit> ended = with(retracted, closed);
            KourierFile.verify(ended, registry);
            KourierView view = KourierView.of(ended);
            assertEquals(KourierTerm.CLOSE_THREAD.id(), Ids.uuid(roundClose(ended, closed)
                    .field(ROUND_CLOSE, "Routing decision").getPublicId()));
            assertEquals(List.of(), roundClose(ended, closed).field(ROUND_CLOSE, "Side-logged bundles")
                    .getPublicIds().getPublicIdsList());
            KourierView.Entry disposition = view.latest(KourierPattern.KOURIER_DISPOSITION).getFirst();
            assertEquals(KourierTerm.THREAD_CLOSED_UNSETTLED.id(), Ids.uuid(
                    disposition.field(KourierPattern.KOURIER_DISPOSITION, "Thread outcome").getPublicId()));
            assertEquals(KourierTerm.NO_DISPOSITION_CHOSEN.id(), Ids.uuid(
                    disposition.field(KourierPattern.KOURIER_DISPOSITION, "Chosen disposition").getPublicId()));
            assertEquals(List.of(), view.outstandingRequests());
            KourierView.Entry request = view.latest(KourierPattern.KOURIER_REQUEST).getFirst();
            assertEquals(KourierTerm.REQUEST_UNSATISFIABLE.id(), Ids.uuid(
                    request.field(KourierPattern.KOURIER_REQUEST, "Request state").getPublicId()));
            assertEquals(Kernel.CLOSED_UNSETTLED_REASON,
                    request.field(KourierPattern.KOURIER_REQUEST, "Request state reason").getStringValue());
            assertEquals(List.of(), view.latest(KourierPattern.KOURIER_PERFORMANCE));
            assertTrue(kernel.contribute(ended).isEmpty());
        }
    }

    @Test
    void firstCloseReproducesCommitFourOfTheSettledKourier() {
        List<Commit> settled = golden("mail-settled");
        List<Commit> midRound = golden("mail-mid-round");
        FixedPolicy policy = surface();

        Commit close = kernel(policy).contribute(midRound).orElseThrow();

        assertArrayEquals(settled.get(3).contentHash(), close.contentHash());
        assertEquals(settled.get(3), close);
        assertEquals(settled.getFirst().time() + 2, close.time());
        assertEquals(List.of(midRound.subList(0, 1)), policy.shownCommits());
        assertEquals(List.of(midRound.subList(1, 3)), policy.shownBundles());
        assertRoundClose(with(midRound, close), close, 1, midRound.subList(1, 3), List.of(), SURFACE);
        assertEquals(1, KourierFile.heads(with(midRound, close)).size());
        KourierFile.verify(with(midRound, close), registry);
    }

    @Test
    void secondCloseReproducesCommitSixOfTheSettledKourier() throws IOException {
        List<Commit> settled = golden("mail-settled");
        List<Commit> ratified = settled.subList(0, 5);
        UUID ratification = Ids.uuid(by(settled, CURATOR).records().getFirst().getSemanticChronology()
                .getPublicId());
        FixedPolicy policy = new FixedPolicy(SETTLE, List.of(ratification));

        Commit close = kernel(policy).contribute(ratified).orElseThrow();

        assertArrayEquals(settled.get(5).contentHash(), close.contentHash());
        assertEquals(settled.get(5), close);
        assertEquals(settled.get(4).time() + 1, close.time());
        assertEquals(List.of(settled.subList(0, 4)), policy.shownCommits());
        assertEquals(List.of(settled.subList(4, 5)), policy.shownBundles());
        assertEquals(4, close.records().size());
        assertArrayEquals(Files.readAllBytes(Path.of("golden", "mail-settled.kourier.pb")),
                KourierFile.bytes(with(ratified, close)));
        KourierFile.verify(with(ratified, close), registry);
        assertTrue(KourierView.of(with(ratified, close)).outstandingRequests().isEmpty());
    }

    @Test
    void sameCommitsGiveTheSameCommitInAnyOrder() {
        List<Commit> midRound = golden("mail-mid-round");

        Commit first = kernel(surface()).contribute(midRound).orElseThrow();
        Commit second = kernel(surface()).contribute(midRound).orElseThrow();
        Commit reversed = kernel(surface()).contribute(midRound.reversed()).orElseThrow();

        assertEquals(first, second);
        assertEquals(first, reversed);
        assertArrayEquals(first.signature(), reversed.signature());
    }

    @Test
    void kernelHoldsNoContentGrantAndStillCloses() {
        List<Commit> midRound = golden("mail-mid-round");

        assertThrows(KourierException.class, () -> MailKourier.contentKey(midRound, kernelKey));
        assertThrows(KourierException.class, () -> MailKourier.groundsText(midRound,
                Ids.uuid(by(midRound, LANGUAGE).records().getFirst().getSemanticChronology().getPublicId()),
                kernelKey));
        assertTrue(kernel(surface()).contribute(midRound).isPresent());
    }

    // ---- when the kernel writes nothing ------------------------------------------------------

    @Test
    void kourierAtRestIsNotClosedAgain() {
        FixedPolicy policy = surface();

        assertEquals(Optional.empty(), kernel(policy).contribute(golden("mail-settled")));
        assertTrue(policy.shownCommits().isEmpty());
    }

    @Test
    void roundWithNoBundleIsNotClosed() {
        FixedPolicy policy = surface();

        assertEquals(Optional.empty(), kernel(policy).contribute(golden("mail-fresh")));
        assertEquals(Optional.empty(), kernel(policy).contribute(golden("mail-settled").subList(0, 4)));
        assertTrue(policy.shownCommits().isEmpty());
    }

    @Test
    void kourierWhoseHopBudgetIsUsedUpIsNotClosedAgain() {
        for (long budget = 1; budget <= 3; budget++) {
            Commit launch = MailKourier.launch(GoldenKouriers.message(), FixedPolicy.POLICY, budget,
                    GoldenKouriers.key("Golden mail adapter"), registry.readersFor(TOPIC),
                    ServiceKey.testRandom("kernel test content|" + budget));
            UUID kourier = launch.kourier();
            Commit scored = move(GoldenKouriers.key(SCORING), launch.time() + 1, List.of(launch), kourier,
                    KourierTerm.ASSERT_MOVE, KourierTerm.ARCHIVE_MAIL);
            Commit read = move(GoldenKouriers.key(LANGUAGE), launch.time() + 1, List.of(launch), kourier,
                    KourierTerm.ASSERT_MOVE, KourierTerm.REPLY_NEEDED);
            List<Commit> midRound = with(List.of(launch), scored, read);
            FixedPolicy policy = surface();

            Optional<Commit> close = kernel(policy).contribute(midRound);

            if (budget <= 2) {
                assertEquals(Optional.empty(), close, "two commits after launch reach a budget of " + budget);
                assertTrue(policy.shownCommits().isEmpty());
            } else {
                assertTrue(close.isPresent());
                KourierFile.verify(with(midRound, close.get()), registry);
            }
        }
    }

    // ---- legality ----------------------------------------------------------------------------

    @Test
    void bundleByAServiceTheRegistryDoesNotKnowIsSideLogged() throws IOException {
        // A service whose key the station trusts, so the kourier verifies, but with no capability.
        UUID strangerService = Ids.t5(GoldenKouriers.NAMESPACE, "Kernel test stranger");
        ServiceKey stranger = ServiceKey.testKeyFromSeed(strangerService, 1, "kernel test key|stranger");
        SemanticVersion.Builder version = SemanticVersion.newBuilder()
                .setStampChronologyPublicId(Ids.pb(Ids.t5(strangerService, "registry stamp")));
        List<Object> values = List.of(KourierTerm.ED25519_SIGNATURE.id(), stranger.publicKey(),
                KourierTerm.X25519_KEY_AGREEMENT.id(), stranger.encryptionPublicKey(), List.of());
        for (int i = 0; i < values.size(); i++) {
            version.addFields(CommitBuilder.field(KourierPattern.SERVICE_KEY.fields().get(i).type(),
                    values.get(i)));
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bytes.writeBytes(GoldenKouriers.registry());
        TinkarMsg.newBuilder().setSemanticChronology(SemanticChronology.newBuilder()
                .setPublicId(Ids.pb(stranger.keySemantic()))
                .setReferencedComponentPublicId(Ids.pb(strangerService))
                .setPatternForSemanticPublicId(Ids.pb(KourierPattern.SERVICE_KEY.id()))
                .addSemanticVersions(version)).build().writeDelimitedTo(bytes);
        RegistryFile withStranger = RegistryFile.read(bytes.toByteArray(), UUID::equals);

        List<Commit> fresh = golden("mail-fresh");
        Commit launch = fresh.getFirst();
        Commit strange = move(stranger, launch.time() + 1, fresh, launch.kourier(),
                KourierTerm.ASSERT_MOVE, KourierTerm.ARCHIVE_MAIL);
        List<Commit> kourier = with(fresh, strange);
        FixedPolicy policy = surface();
        Kernel kernel = new Kernel(kernelKey, policy, withStranger);

        assertEquals(List.of(new Round.SideLogged(strange, Refusal.UNKNOWN_SERVICE)),
                kernel.round(kourier).orElseThrow().sideLogged());
        Commit close = kernel.contribute(kourier).orElseThrow();

        assertRoundClose(with(kourier, close), close, 1, List.of(), List.of(strange), SURFACE);
        assertEquals(List.of(List.of()), policy.shownBundles());
        assertEquals(1, close.records().size());
        KourierFile.verify(with(kourier, close), withStranger);
    }

    @Test
    void bundleWithAMoveTheServicesCapabilityDoesNotAdmitIsSideLogged() {
        List<Commit> midRound = golden("mail-mid-round");
        Commit launch = midRound.getFirst();
        // The scoring service may assert, retract and refine. It may not clarify.
        Commit clarify = move(GoldenKouriers.key(SCORING), launch.time() + 2, List.of(by(midRound, SCORING)),
                launch.kourier(), KourierTerm.CLARIFY_MOVE, KourierTerm.ARCHIVE_MAIL);
        List<Commit> kourier = with(midRound, clarify);
        FixedPolicy policy = surface();

        assertEquals(List.of(new Round.SideLogged(clarify, Refusal.MOVE_NOT_ADMITTED)),
                kernel(policy).round(kourier).orElseThrow().sideLogged());
        Commit close = kernel(policy).contribute(kourier).orElseThrow();

        assertRoundClose(with(kourier, close), close, 1, midRound.subList(1, 3), List.of(clarify), SURFACE);
        assertEquals(List.of(midRound.subList(1, 3)), policy.shownBundles());
        assertEquals(launch.time() + 3, close.time());
        assertEquals(1, KourierFile.heads(with(kourier, close)).size());
        KourierFile.verify(with(kourier, close), registry);
    }

    @Test
    void bundleWhoseTargetIsNotInTheCommitsItReadIsSideLogged() {
        List<Commit> midRound = golden("mail-mid-round");
        Commit launch = midRound.getFirst();
        Commit scored = by(midRound, SCORING);
        UUID archiveRecommendation = recommendationId(GoldenKouriers.key(SCORING), launch.kourier(),
                launch.kourier(), KourierTerm.ASSERT_MOVE, KourierTerm.ARCHIVE_MAIL);
        // The language service read the launch commit only, so it cannot have read the scoring
        // service's recommendation, which was written beside it.
        Commit retract = move(GoldenKouriers.key(LANGUAGE), launch.time() + 1, List.of(launch),
                archiveRecommendation, KourierTerm.RETRACT_MOVE, KourierTerm.ARCHIVE_MAIL);
        List<Commit> kourier = with(List.of(launch, scored), retract);
        FixedPolicy policy = surface();

        assertEquals(List.of(new Round.SideLogged(retract, Refusal.TARGET_NOT_READ)),
                kernel(policy).round(kourier).orElseThrow().sideLogged());
        Commit close = kernel(policy).contribute(kourier).orElseThrow();

        assertRoundClose(with(kourier, close), close, 1, List.of(scored), List.of(retract), SURFACE);
        assertEquals(List.of(List.of(scored)), policy.shownBundles());
        KourierFile.verify(with(kourier, close), registry);
    }

    @Test
    void sameMoveIsCastOnceItsTargetWasRead() {
        List<Commit> midRound = golden("mail-mid-round");
        Commit launch = midRound.getFirst();
        Commit scored = by(midRound, SCORING);
        UUID archiveRecommendation = recommendationId(GoldenKouriers.key(SCORING), launch.kourier(),
                launch.kourier(), KourierTerm.ASSERT_MOVE, KourierTerm.ARCHIVE_MAIL);
        Commit retract = move(GoldenKouriers.key(SCORING), launch.time() + 2, List.of(scored),
                archiveRecommendation, KourierTerm.RETRACT_MOVE, KourierTerm.ARCHIVE_MAIL);
        List<Commit> kourier = with(List.of(launch, scored), retract);

        Commit close = kernel(surface()).contribute(kourier).orElseThrow();

        assertRoundClose(with(kourier, close), close, 1, List.of(scored, retract), List.of(), SURFACE);
        KourierFile.verify(with(kourier, close), registry);
    }

    @Test
    void concedeWhoseTargetIsNotARecommendationIsSideLogged() {
        List<Commit> surfaced = golden("mail-settled").subList(0, 4);
        Commit roundOne = surfaced.get(3);
        // The curator concedes the envelope, which is no recommendation.
        Commit concession = move(GoldenKouriers.key(CURATOR), roundOne.time() + 1000, List.of(roundOne),
                roundOne.kourier(), KourierTerm.CONCEDE_MOVE, KourierTerm.REPLY_NEEDED);
        List<Commit> kourier = with(surfaced, concession);
        FixedPolicy policy = surface();

        assertEquals(List.of(new Round.SideLogged(concession, Refusal.TARGET_NOT_A_RECOMMENDATION)),
                kernel(policy).round(kourier).orElseThrow().sideLogged());
        Commit close = kernel(policy).contribute(kourier).orElseThrow();

        assertRoundClose(with(kourier, close), close, 2, List.of(), List.of(concession), SURFACE);
        assertEquals(List.of(List.of()), policy.shownBundles());
        assertEquals(List.of(surfaced), policy.shownCommits());
        assertEquals(1, KourierView.of(with(kourier, close)).outstandingRequests().size());
        KourierFile.verify(with(kourier, close), registry);
    }

    @Test
    void ofTwoBundlesByOneServiceWithTheSamePriorCommitsTheEarlierIsCast() {
        List<Commit> midRound = golden("mail-mid-round");
        Commit launch = midRound.getFirst();
        Commit second = move(GoldenKouriers.key(SCORING), launch.time() + 2, List.of(launch), launch.kourier(),
                KourierTerm.ASSERT_MOVE, KourierTerm.KEEP_IN_INBOX);
        List<Commit> kourier = with(midRound, second);
        FixedPolicy policy = surface();

        assertEquals(List.of(new Round.SideLogged(second, Refusal.SAME_PRIOR_COMMITS)),
                kernel(policy).round(kourier).orElseThrow().sideLogged());
        Commit close = kernel(policy).contribute(kourier).orElseThrow();

        assertRoundClose(with(kourier, close), close, 1, midRound.subList(1, 3), List.of(second), SURFACE);
        assertEquals(List.of(midRound.subList(1, 3)), policy.shownBundles());
        assertEquals(launch.time() + 3, close.time());
        assertEquals(1, KourierFile.heads(with(kourier, close)).size());
        KourierFile.verify(with(kourier, close), registry);
    }

    @Test
    void recommendationInASideLoggedBundleCannotBeConceded() {
        List<Commit> midRound = golden("mail-mid-round");
        Commit launch = midRound.getFirst();
        ServiceKey scoring = GoldenKouriers.key(SCORING);
        Commit second = move(scoring, launch.time() + 2, List.of(launch), launch.kourier(),
                KourierTerm.ASSERT_MOVE, KourierTerm.KEEP_IN_INBOX);
        List<Commit> roundOne = with(midRound, second);
        Commit closeOne = kernel(surface()).contribute(roundOne).orElseThrow();
        UUID sideLoggedRecommendation = recommendationId(scoring, launch.kourier(), launch.kourier(),
                KourierTerm.ASSERT_MOVE, KourierTerm.KEEP_IN_INBOX);
        Commit concession = move(GoldenKouriers.key(CURATOR), closeOne.time() + 1000, List.of(closeOne),
                sideLoggedRecommendation, KourierTerm.CONCEDE_MOVE, KourierTerm.KEEP_IN_INBOX);
        List<Commit> kourier = with(roundOne, closeOne, concession);

        assertEquals(List.of(new Round.SideLogged(concession, Refusal.TARGET_NOT_READ)),
                kernel(surface()).round(kourier).orElseThrow().sideLogged());
        Commit closeTwo = kernel(surface()).contribute(kourier).orElseThrow();

        assertRoundClose(with(kourier, closeTwo), closeTwo, 2, List.of(), List.of(concession), SURFACE);
        KourierFile.verify(with(kourier, closeTwo), registry);
    }

    // ---- routing and settling ----------------------------------------------------------------

    @Test
    void anotherRoundIsRecordedAndLeavesTheRequestOutstanding() {
        List<Commit> midRound = golden("mail-mid-round");

        Commit close = kernel(new FixedPolicy(KourierTerm.ANOTHER_ROUND.id(), List.of()))
                .contribute(midRound).orElseThrow();

        assertRoundClose(with(midRound, close), close, 1, midRound.subList(1, 3), List.of(),
                KourierTerm.ANOTHER_ROUND.id());
        assertEquals(1, close.records().size());
        assertEquals(1, KourierView.of(with(midRound, close)).outstandingRequests().size());
        KourierFile.verify(with(midRound, close), registry);
    }

    @Test
    void settlingOnAnAssertionChoosesItsValueAndListsItAlone() {
        List<Commit> midRound = golden("mail-mid-round");
        UUID kourier = midRound.getFirst().kourier();
        UUID replyRecommendation = recommendationId(GoldenKouriers.key(LANGUAGE), kourier, kourier,
                KourierTerm.ASSERT_MOVE, KourierTerm.REPLY_NEEDED);
        UUID archiveRecommendation = recommendationId(GoldenKouriers.key(SCORING), kourier, kourier,
                KourierTerm.ASSERT_MOVE, KourierTerm.ARCHIVE_MAIL);

        Commit close = kernel(new FixedPolicy(SETTLE, List.of(replyRecommendation, archiveRecommendation)))
                .contribute(midRound).orElseThrow();

        List<Commit> settled = with(midRound, close);
        KourierPattern disposition = KourierPattern.KOURIER_DISPOSITION;
        KourierView.Entry entry = KourierView.of(settled).latest(disposition).getFirst();
        assertEquals(KourierTerm.THREAD_SETTLED.id(),
                Ids.uuid(entry.field(disposition, "Thread outcome").getPublicId()));
        assertEquals(KourierTerm.REPLY_NEEDED.id(),
                Ids.uuid(entry.field(disposition, "Chosen disposition").getPublicId()));
        assertEquals(List.of(replyRecommendation), uuids(entry.field(disposition, "Settled recommendations")));
        assertTrue(KourierView.of(settled).outstandingRequests().isEmpty());
        assertFalse(KourierView.of(settled).latest(KourierPattern.KOURIER_PERFORMANCE).isEmpty());
        KourierFile.verify(settled, registry);
        assertEquals(Optional.empty(), kernel(surface()).contribute(settled));
    }

    @Test
    void settlingWithoutARecommendationThatCountsIsRefused() {
        List<Commit> midRound = golden("mail-mid-round");

        assertThrows(KourierException.class,
                () -> kernel(new FixedPolicy(SETTLE, List.of())).contribute(midRound));
        assertThrows(KourierException.class,
                () -> kernel(new FixedPolicy(SETTLE, List.of(midRound.getFirst().kourier()))).contribute(midRound));
    }

    @Test
    void decisionThatIsNotARoutingDecisionIsRefused() {
        List<Commit> midRound = golden("mail-mid-round");

        assertThrows(KourierException.class,
                () -> kernel(new FixedPolicy(KourierTerm.THREAD_SETTLED.id(), List.of())).contribute(midRound));
    }
}
