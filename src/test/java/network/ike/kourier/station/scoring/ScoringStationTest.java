package network.ike.kourier.station.scoring;

import network.ike.kourier.Commit;
import network.ike.kourier.Ids;
import network.ike.kourier.KourierException;
import network.ike.kourier.KourierFile;
import network.ike.kourier.KourierPattern;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.KourierView;
import network.ike.kourier.MailKourier;
import network.ike.kourier.StationKey;
import network.ike.kourier.golden.GoldenKouriers;
import network.ike.kourier.keys.FileKeyVault;
import network.ike.kourier.node.file.FileKourierNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The scoring station against the golden kouriers and against histories of settled kouriers
 * built for the purpose.
 */
class ScoringStationTest {

    private static final KourierPattern RECOMMENDATION = KourierPattern.RECOMMENDATION;
    private static final KourierPattern SCORE = KourierPattern.RECOMMENDATION_SCORE;
    private static final StationKey KEY = GoldenKouriers.key("Golden scoring station");
    private static final UUID SCORING = KEY.station();
    private static final UUID LANGUAGE = GoldenKouriers.station("Golden language station");
    private static final String DANA = "Dana Example <dana@example.org>";
    private static final String LIST = "Release notes <notes.lists.example.org>";

    /** Four settled kouriers from Dana, three of them Reply needed, and three from one list. */
    private static List<List<Commit>> settledKouriers() {
        List<List<Commit>> kouriers = new ArrayList<>();
        kouriers.add(TestKouriers.settled("h1@mail.example.org", DANA, "", KourierTerm.REPLY_NEEDED, true));
        kouriers.add(TestKouriers.settled("h2@mail.example.org", "dana@example.org", "",
                KourierTerm.REPLY_NEEDED, true));
        kouriers.add(TestKouriers.settled("h3@mail.example.org", "DANA@EXAMPLE.ORG", "",
                KourierTerm.REPLY_NEEDED, false));
        kouriers.add(TestKouriers.settled("h4@mail.example.org", DANA, "", KourierTerm.ARCHIVE_MAIL, false));
        kouriers.add(TestKouriers.settled("l1@lists.example.org", "Ann <ann@example.com>", LIST,
                KourierTerm.KEEP_IN_INBOX, false));
        kouriers.add(TestKouriers.settled("l2@lists.example.org", "Bo <bo@example.com>", LIST,
                KourierTerm.UNSUBSCRIBE_FROM_LIST, false));
        kouriers.add(TestKouriers.settled("l3@lists.example.org", "Cy <cy@example.com>", "notes.lists.example.org",
                KourierTerm.UNSUBSCRIBE_FROM_LIST, false));
        return kouriers;
    }

    private static KourierView.Entry only(List<KourierView.Entry> entries) {
        assertEquals(1, entries.size());
        return entries.getFirst();
    }

    private static List<KourierView.Entry> writtenBy(List<Commit> kourier, Commit commit, KourierPattern pattern) {
        List<KourierView.Entry> written = new ArrayList<>();
        for (KourierView.Entry entry : KourierView.of(kourier).latest(pattern)) {
            if (entry.commit().equals(commit.id())) {
                written.add(entry);
            }
        }
        return written;
    }

    private static UUID concept(KourierView.Entry entry, KourierPattern pattern, String meaningName) {
        return Ids.uuid(entry.field(pattern, meaningName).getPublicId());
    }

    private static float value(KourierView.Entry score) {
        return score.field(SCORE, "Score value").getFloatValue();
    }

    private static long evidence(KourierView.Entry score) {
        return score.field(SCORE, "Score evidence count").getLong().getValue();
    }

    @Test
    void aFreshKourierGetsOneCommitAfterTheLaunchThatVerifies() {
        List<Commit> fresh = GoldenKouriers.fresh();
        ScoringStation station = new ScoringStation(KEY, ScoringHistory.empty());

        Commit commit = station.contribute(fresh).orElseThrow();

        assertEquals(List.of(fresh.getFirst().id()), commit.priors());
        assertEquals(SCORING, commit.author());
        assertEquals(fresh.getFirst().time() + 1, commit.time());
        List<Commit> appended = TestKouriers.with(fresh, commit);
        assertEquals(fresh.getFirst().kourier(), KourierFile.verify(appended, TestKouriers.registry()));
        assertEquals(2, commit.records().size());
    }

    @Test
    void theSameInputsGiveTheSameContentHash() {
        ScoringHistory history = ScoringHistory.of(settledKouriers());
        Commit first = new ScoringStation(KEY, history).contribute(GoldenKouriers.fresh()).orElseThrow();
        Commit again = new ScoringStation(KEY, ScoringHistory.of(settledKouriers()))
                .contribute(GoldenKouriers.fresh()).orElseThrow();

        assertArrayEquals(first.contentHash(), again.contentHash());
        assertEquals(first.id(), again.id());
        assertArrayEquals(first.hash(), again.hash());
        assertArrayEquals(KourierFile.bytes(TestKouriers.with(GoldenKouriers.fresh(), first)),
                KourierFile.bytes(TestKouriers.with(GoldenKouriers.fresh(), again)));
    }

    @Test
    void aScoreWithNoHistoryIsThePriorWithEvidenceCountZero() {
        List<Commit> fresh = GoldenKouriers.fresh();
        UUID kourier = fresh.getFirst().kourier();
        Commit commit = new ScoringStation(KEY, ScoringHistory.empty()).contribute(fresh).orElseThrow();
        List<Commit> appended = TestKouriers.with(fresh, commit);

        KourierView.Entry recommendation = only(writtenBy(appended, commit, RECOMMENDATION));
        KourierView.Entry score = only(writtenBy(appended, commit, SCORE));

        assertEquals(TestKouriers.recommendation(kourier, SCORING, KourierTerm.ARCHIVE_MAIL),
                recommendation.semantic());
        assertEquals(KourierTerm.ASSERT_MOVE.id(), concept(recommendation, RECOMMENDATION, "Dialog move"));
        assertEquals(KourierTerm.ARCHIVE_MAIL.id(), concept(recommendation, RECOMMENDATION, "Recommended value"));
        assertEquals(MailKourier.scoreId(recommendation.semantic(), SCORING, KourierTerm.CALIBRATED_PROBABILITY.id()),
                score.semantic());
        assertEquals(recommendation.semantic(), score.referencedComponent());
        assertEquals(KourierTerm.CALIBRATED_PROBABILITY.id(), concept(score, SCORE, "Score kind"));
        assertEquals((float) (1.0 / 7.0), value(score));
        assertEquals(0L, evidence(score));
    }

    @Test
    void theRecommendationHasEmptyGroundsAndBindsTheHeadsItRead() {
        List<Commit> fresh = GoldenKouriers.fresh();
        Commit commit = new ScoringStation(KEY, ScoringHistory.empty()).contribute(fresh).orElseThrow();
        KourierView.Entry recommendation = only(writtenBy(TestKouriers.with(fresh, commit), commit, RECOMMENDATION));

        assertEquals(0, recommendation.field(RECOMMENDATION, "Grounds text").getBytesValue().size());
        assertEquals(KourierTerm.GROUND_NOT_APPLICABLE.id(), concept(recommendation, RECOMMENDATION, "Ground class"));
        assertEquals(KourierTerm.AES_256_GCM_CIPHER.id(), concept(recommendation, RECOMMENDATION, "Content cipher"));
        assertEquals(KourierTerm.CONCEPT_SELECTION.id(), concept(recommendation, RECOMMENDATION, "Formal system"));
        assertEquals(List.of(Ids.pb(fresh.getFirst().id())),
                recommendation.field(RECOMMENDATION, "Read binding").getPublicIds().getPublicIdsList());
        assertEquals(0, recommendation.field(RECOMMENDATION, "Superseded recommendations").getPublicIds()
                .getPublicIdsCount());
    }

    @Test
    void theAssertedDispositionAndTheEvidenceFollowTheSendersHistory() {
        ScoringHistory history = ScoringHistory.of(settledKouriers());
        List<Commit> fresh = GoldenKouriers.fresh();
        Commit commit = new ScoringStation(KEY, history).contribute(fresh).orElseThrow();
        List<Commit> appended = TestKouriers.with(fresh, commit);

        KourierView.Entry recommendation = only(writtenBy(appended, commit, RECOMMENDATION));
        KourierView.Entry score = only(writtenBy(appended, commit, SCORE));

        // Dana: four settled kouriers, three of them Reply needed. (3 + 1) / (4 + 7).
        assertEquals(KourierTerm.REPLY_NEEDED.id(), concept(recommendation, RECOMMENDATION, "Recommended value"));
        assertEquals((float) (4.0 / 11.0), value(score), 1e-6f);
        assertEquals(4L, evidence(score));
        KourierFile.verify(appended, TestKouriers.registry());
    }

    @Test
    void aListsHistoryIsUsedWhoeverSentTheMessage() {
        ScoringHistory history = ScoringHistory.of(settledKouriers());
        List<Commit> fresh = List.of(TestKouriers.launch("n1@lists.example.org", DANA, LIST, false));
        Commit commit = new ScoringStation(KEY, history).contribute(fresh).orElseThrow();
        List<Commit> appended = TestKouriers.with(fresh, commit);

        KourierView.Entry recommendation = only(writtenBy(appended, commit, RECOMMENDATION));
        KourierView.Entry score = only(writtenBy(appended, commit, SCORE));

        // The list: three settled kouriers, two of them Unsubscribe from list. (2 + 1) / (3 + 7).
        assertEquals(KourierTerm.UNSUBSCRIBE_FROM_LIST.id(),
                concept(recommendation, RECOMMENDATION, "Recommended value"));
        assertEquals(0.3f, value(score), 1e-6f);
        assertEquals(3L, evidence(score));
    }

    @Test
    void aSenderTheHistoryDoesNotKnowGetsThePrior() {
        ScoringHistory history = ScoringHistory.of(settledKouriers());
        List<Commit> fresh = List.of(TestKouriers.launch("n2@mail.example.org", "Eve <eve@example.com>", "", false));
        Commit commit = new ScoringStation(KEY, history).contribute(fresh).orElseThrow();
        List<Commit> appended = TestKouriers.with(fresh, commit);

        assertEquals(KourierTerm.ARCHIVE_MAIL.id(),
                concept(only(writtenBy(appended, commit, RECOMMENDATION)), RECOMMENDATION, "Recommended value"));
        KourierView.Entry score = only(writtenBy(appended, commit, SCORE));
        assertEquals((float) (1.0 / 7.0), value(score));
        assertEquals(0L, evidence(score));
    }

    @Test
    void theHistorySummarisesSettledKouriersAndPassesOverOpenOnes() {
        List<List<Commit>> kouriers = settledKouriers();
        for (List<Commit> kourier : kouriers) {
            KourierFile.verify(kourier, TestKouriers.registry());
        }
        kouriers.add(GoldenKouriers.midRound());
        kouriers.add(kouriers.getFirst());
        ScoringHistory history = ScoringHistory.of(kouriers);
        HistoryKey dana = new HistoryKey(HistoryKey.Kind.SENDER, "dana@example.org");
        HistoryKey list = new HistoryKey(HistoryKey.Kind.LIST, "notes.lists.example.org");
        UUID none = new UUID(0, 0);

        assertEquals(7, history.size());
        assertEquals(List.of(list, dana), List.copyOf(history.keys()));
        assertEquals(4L, history.settled(dana, none));
        assertEquals(3L, history.settled(dana, KourierTerm.REPLY_NEEDED, none));
        assertEquals(1L, history.settled(dana, KourierTerm.ARCHIVE_MAIL, none));
        assertEquals(2L, history.replied(dana, none));
        assertEquals(3L, history.settled(list, none));
        assertEquals(2L, history.settled(list, KourierTerm.UNSUBSCRIBE_FROM_LIST, none));
        assertEquals(0L, history.replied(list, none));
        assertEquals(0L, ScoringHistory.empty().settled(dana, none));
    }

    @Test
    void aKourierIsNeverEvidenceForItsOwnScore() {
        List<Commit> settled = GoldenKouriers.settled();
        List<List<Commit>> kouriers = settledKouriers();
        kouriers.add(settled);
        ScoringHistory history = ScoringHistory.of(kouriers);
        HistoryKey dana = new HistoryKey(HistoryKey.Kind.SENDER, "dana@example.org");

        assertEquals(5L, history.settled(dana, new UUID(0, 0)));
        Commit withItself = new ScoringStation(KEY, history).contribute(GoldenKouriers.fresh()).orElseThrow();
        Commit without = new ScoringStation(KEY, ScoringHistory.of(settledKouriers()))
                .contribute(GoldenKouriers.fresh()).orElseThrow();
        assertArrayEquals(without.contentHash(), withItself.contentHash());
    }

    @Test
    void theHistoryIsBuiltFromTheKouriersANodeHolds(@TempDir Path folder) {
        FileKourierNode node = FileKourierNode.open(folder, TestKouriers.registry());
        for (List<Commit> kourier : settledKouriers()) {
            node.accept(KourierFile.bytes(kourier));
        }
        node.accept(KourierFile.bytes(GoldenKouriers.fresh()));
        ScoringHistory history = ScoringHistory.of(node);

        assertEquals(7, history.size());
        Commit fromNode = new ScoringStation(KEY, history).contribute(GoldenKouriers.fresh()).orElseThrow();
        Commit fromList = new ScoringStation(KEY, ScoringHistory.of(settledKouriers()))
                .contribute(GoldenKouriers.fresh()).orElseThrow();
        assertArrayEquals(fromList.contentHash(), fromNode.contentHash());
    }

    @Test
    void itScoresEachOpenRecommendationOfOtherStations() {
        ScoringHistory history = ScoringHistory.of(settledKouriers());
        Commit launch = GoldenKouriers.fresh().getFirst();
        UUID kourier = launch.kourier();
        Commit language = TestKouriers.languageAssertion(launch, KourierTerm.ARCHIVE_MAIL);
        Commit curator = new network.ike.kourier.CommitBuilder(kourier, GoldenKouriers.station("Golden curator"),
                KourierTerm.KOURIER_MODULE.id(), launch.time() + 1, List.of(launch))
                .semantic(TestKouriers.recommendation(kourier, GoldenKouriers.station("Golden curator"),
                                KourierTerm.DEFER_MAIL), RECOMMENDATION, kourier,
                        KourierTerm.ASSERT_MOVE.id(), KourierTerm.CHOOSE_DISPOSITION.id(),
                        KourierTerm.CONCEPT_SELECTION.id(), KourierTerm.DEFER_MAIL.id(),
                        KourierTerm.GROUND_NOT_APPLICABLE.id(), KourierTerm.AES_256_GCM_CIPHER.id(), new byte[0],
                        List.of(launch.id()), List.of())
                .seal(GoldenKouriers.key("Golden curator"));
        List<Commit> shown = KourierFile.order(List.of(launch, language, curator));

        Commit commit = new ScoringStation(KEY, history).contribute(shown).orElseThrow();
        List<Commit> appended = TestKouriers.with(shown, commit);
        KourierFile.verify(appended, TestKouriers.registry());

        List<UUID> heads = new ArrayList<>();
        for (Commit head : KourierFile.heads(shown)) {
            heads.add(head.id());
        }
        assertEquals(2, heads.size());
        assertEquals(heads, commit.priors());
        assertEquals(launch.time() + 2, commit.time());

        UUID own = TestKouriers.recommendation(kourier, SCORING, KourierTerm.REPLY_NEEDED);
        UUID archive = TestKouriers.recommendation(kourier, LANGUAGE, KourierTerm.ARCHIVE_MAIL);
        UUID defer = TestKouriers.recommendation(kourier, GoldenKouriers.station("Golden curator"),
                KourierTerm.DEFER_MAIL);
        assertEquals(own, only(writtenBy(appended, commit, RECOMMENDATION)).semantic());
        List<KourierView.Entry> scores = writtenBy(appended, commit, SCORE);
        assertEquals(3, scores.size());
        Map<UUID, Float> expected = Map.of(
                own, (float) (4.0 / 11.0), archive, (float) (2.0 / 11.0), defer, (float) (1.0 / 11.0));
        for (KourierView.Entry score : scores) {
            assertEquals(expected.get(score.referencedComponent()), value(score), 1e-6f);
            assertEquals(4L, evidence(score));
            assertEquals(MailKourier.scoreId(score.referencedComponent(), SCORING,
                    KourierTerm.CALIBRATED_PROBABILITY.id()), score.semantic());
        }
    }

    @Test
    void shownItsOwnAssertionItScoresOnlyWhatIsNewAndThenHasNothingToAdd() {
        List<Commit> midRound = GoldenKouriers.midRound();
        UUID kourier = midRound.getFirst().kourier();
        ScoringStation station = new ScoringStation(KEY, ScoringHistory.empty());

        Commit commit = station.contribute(midRound).orElseThrow();
        List<Commit> appended = TestKouriers.with(midRound, commit);
        KourierFile.verify(appended, TestKouriers.registry());

        assertEquals(2, commit.priors().size());
        assertTrue(writtenBy(appended, commit, RECOMMENDATION).isEmpty());
        KourierView.Entry score = only(writtenBy(appended, commit, SCORE));
        assertEquals(TestKouriers.recommendation(kourier, LANGUAGE, KourierTerm.REPLY_NEEDED),
                score.referencedComponent());
        assertEquals(0L, evidence(score));
        assertEquals(Optional.empty(), station.contribute(appended));
    }

    @Test
    void aRetractedRecommendationIsNotScored() {
        Commit launch = GoldenKouriers.fresh().getFirst();
        UUID kourier = launch.kourier();
        Commit asserted = TestKouriers.languageAssertion(launch, KourierTerm.DEFER_MAIL);
        UUID deferred = TestKouriers.recommendation(kourier, LANGUAGE, KourierTerm.DEFER_MAIL);
        Commit retracted = new network.ike.kourier.CommitBuilder(kourier, LANGUAGE, KourierTerm.KOURIER_MODULE.id(),
                asserted.time() + 1, List.of(asserted))
                .semantic(MailKourier.recommendationId(kourier, LANGUAGE, deferred, KourierTerm.RETRACT_MOVE.id(),
                                KourierTerm.CHOOSE_DISPOSITION.id(), KourierTerm.DEFER_MAIL.id()),
                        RECOMMENDATION, deferred,
                        KourierTerm.RETRACT_MOVE.id(), KourierTerm.CHOOSE_DISPOSITION.id(),
                        KourierTerm.CONCEPT_SELECTION.id(), KourierTerm.DEFER_MAIL.id(),
                        KourierTerm.GROUND_NOT_APPLICABLE.id(), KourierTerm.AES_256_GCM_CIPHER.id(), new byte[0],
                        List.of(asserted.id()), List.of())
                .seal(GoldenKouriers.key("Golden language station"));
        List<Commit> shown = KourierFile.order(List.of(launch, asserted, retracted));

        Commit commit = new ScoringStation(KEY, ScoringHistory.empty()).contribute(shown).orElseThrow();
        List<Commit> appended = TestKouriers.with(shown, commit);

        KourierView.Entry score = only(writtenBy(appended, commit, SCORE));
        assertEquals(TestKouriers.recommendation(kourier, SCORING, KourierTerm.ARCHIVE_MAIL),
                score.referencedComponent());
    }

    @Test
    void aSettledKourierGetsNothing() {
        ScoringStation station = new ScoringStation(KEY, ScoringHistory.empty());

        assertEquals(Optional.empty(), station.contribute(GoldenKouriers.settled()));
        assertEquals(Optional.empty(), station.contribute(List.of()));
    }

    @Test
    void aPriorOfArchiveAtFortyOneHundredthsReproducesTheGoldenScoringCommit() {
        Commit golden = null;
        for (Commit commit : GoldenKouriers.midRound()) {
            if (commit.author().equals(SCORING)) {
                golden = commit;
            }
        }
        ScoringPrior prior = ScoringPrior.of(Map.of(KourierTerm.ARCHIVE_MAIL, 0.41), 7);

        Commit reproduced = new ScoringStation(KEY, ScoringHistory.empty(), prior)
                .contribute(GoldenKouriers.fresh()).orElseThrow();
        Commit uniform = new ScoringStation(KEY, ScoringHistory.empty())
                .contribute(GoldenKouriers.fresh()).orElseThrow();

        assertArrayEquals(golden.contentHash(), reproduced.contentHash());
        assertArrayEquals(golden.hash(), reproduced.hash());
        assertEquals(golden.id(), uniform.id());
        assertFalse(java.util.Arrays.equals(golden.contentHash(), uniform.contentHash()));
    }

    @Test
    void aPriorIsCheckedAndSharesWhatIsLeft() {
        ScoringPrior prior = ScoringPrior.of(Map.of(KourierTerm.ARCHIVE_MAIL, 0.4), 2);

        assertEquals(0.4, prior.probability(KourierTerm.ARCHIVE_MAIL));
        assertEquals(0.1, prior.probability(KourierTerm.KEEP_IN_INBOX), 1e-12);
        assertEquals(2.0, prior.strength());
        assertEquals(1.0 / 7.0, ScoringPrior.uniform().probability(KourierTerm.DEFER_MAIL));
        assertThrows(KourierException.class, () -> ScoringPrior.of(Map.of(KourierTerm.ARCHIVE_MAIL, 1.2), 1));
        assertThrows(KourierException.class, () -> ScoringPrior.of(Map.of(KourierTerm.MAIL_TRIAGE, 0.2), 1));
        assertThrows(KourierException.class, () -> ScoringPrior.of(Map.of(), 0));
        assertThrows(KourierException.class, () -> ScoringPrior.of(
                Map.of(KourierTerm.ARCHIVE_MAIL, 0.7, KourierTerm.REPLY_NEEDED, 0.7), 1));
        assertThrows(KourierException.class, () -> prior.probability(KourierTerm.MAIL_TRIAGE));
    }

    @Test
    void aStrongerPriorMovesLessForTheSameHistory() {
        ScoringHistory history = ScoringHistory.of(settledKouriers());
        UUID none = new UUID(0, 0);
        ScoringStation weak = new ScoringStation(KEY, history, ScoringPrior.of(Map.of(), 1));
        ScoringStation strong = new ScoringStation(KEY, history, ScoringPrior.of(Map.of(), 70));

        // (3 + 1/7) / (4 + 1) and (3 + 10) / (4 + 70).
        assertEquals((float) (22.0 / 35.0), weak.score(DANA, "", KourierTerm.REPLY_NEEDED, none).probability(), 1e-6f);
        assertEquals((float) (13.0 / 74.0), strong.score(DANA, "", KourierTerm.REPLY_NEEDED, none).probability(),
                1e-6f);
        assertEquals(KourierTerm.REPLY_NEEDED, strong.likeliest(DANA, "", none));
        assertEquals(new ScoringStation.Score((float) (1.0 / 7.0), 0L),
                weak.score("", "", KourierTerm.REPLY_NEEDED, none));
        float sum = 0;
        for (KourierTerm disposition : ScoringPrior.DISPOSITIONS) {
            sum += weak.score(DANA, "", disposition, none).probability();
        }
        assertEquals(1f, sum, 1e-5f);
    }

    @Test
    void theStationHoldsNoContentGrantAndNeverOpensContent() throws IOException {
        List<Commit> fresh = GoldenKouriers.fresh();

        // The scoring station's key has no grant, so any attempt to open content would throw.
        assertThrows(KourierException.class, () -> MailKourier.contentKey(fresh, KEY));
        assertTrue(new ScoringStation(KEY, ScoringHistory.empty()).contribute(fresh).isPresent());

        // And its sources name none of the methods that open content.
        Path sources = Path.of("src", "main", "java", "network", "ike", "kourier", "station", "scoring");
        List<Path> files;
        try (Stream<Path> listed = Files.list(sources)) {
            files = listed.toList();
        }
        assertTrue(files.size() >= 4);
        for (Path file : files) {
            String source = Files.readString(file);
            for (String forbidden : List.of("messageContent", "contentKey", "groundsText", "ContentCrypto",
                    "Message content", "Grounds text", "Subject line", "Other headers")) {
                assertFalse(source.contains(forbidden), file + " names " + forbidden);
            }
        }
    }

    @Test
    void aKeyVaultSuppliesTheStationsKey(@TempDir Path folder) {
        UUID scoring = Ids.t5(GoldenKouriers.NAMESPACE, "Vault scoring station");
        FileKeyVault vault = new FileKeyVault(folder.resolve("keys"));
        StationKey enrolled = vault.enroll(scoring);
        List<Commit> fresh = GoldenKouriers.fresh();
        ScoringStation station = ScoringStation.of(vault, scoring, ScoringHistory.empty());

        Commit commit = station.contribute(fresh).orElseThrow();
        Commit golden = new ScoringStation(KEY, ScoringHistory.empty()).contribute(fresh).orElseThrow();

        assertEquals(scoring, station.station());
        assertEquals(scoring, commit.author());
        assertEquals(enrolled.keySemantic(), commit.signingKey());
        assertNotEquals(golden.id(), commit.id());
        KourierFile.verify(TestKouriers.with(fresh, commit),
                keySemantic -> vault.key(keySemantic).or(() -> TestKouriers.registry().key(keySemantic)));
    }

    /** The golden message launched with a hop budget of the caller's choosing. */
    private static List<Commit> launchedWithBudget(long hopBudget) {
        return List.of(network.ike.kourier.MailKourier.launch(GoldenKouriers.message(),
                network.ike.kourier.Ids.t5(GoldenKouriers.NAMESPACE, "Golden turn policy rules"), hopBudget,
                GoldenKouriers.key("Golden mail adapter"),
                network.ike.kourier.RegistryFile.read(GoldenKouriers.registry(), java.util.UUID::equals)
                        .readersFor(network.ike.kourier.KourierTerm.MAIL_TRIAGE.id()),
                network.ike.kourier.StationKey.testRandom("hop budget test content")));
    }

    @Test
    void aKourierThatHasUsedUpItsHopBudgetGetsNoBundle() {
        ScoringStation station = new ScoringStation(KEY, ScoringHistory.empty());

        assertTrue(station.contribute(launchedWithBudget(0L)).isEmpty());
        assertTrue(station.contribute(launchedWithBudget(1L)).isPresent());
    }
}
