package network.ike.kourier.policy;

import network.ike.kourier.Commit;
import network.ike.kourier.CommitBuilder;
import network.ike.kourier.Ids;
import network.ike.kourier.KourierFile;
import network.ike.kourier.KourierPattern;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.KourierView;
import network.ike.kourier.MailKourier;
import network.ike.kourier.api.TurnPolicy.Routing;
import network.ike.kourier.golden.GoldenKouriers;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Evrete turn policy against the golden kouriers and against bundles built with the golden
 * test keys.
 */
class EvreteTurnPolicyTest {

    private static final String SCORING = "Golden scoring service";
    private static final String LANGUAGE = "Golden language service";
    private static final String ADAPTER = "Golden mail adapter";
    private static final String CURATOR = "Golden curator";

    private static final UUID MODULE = KourierTerm.KOURIER_MODULE.id();
    private static final UUID ASSERT = KourierTerm.ASSERT_MOVE.id();
    private static final UUID CONCEDE = KourierTerm.CONCEDE_MOVE.id();
    private static final UUID CHALLENGE = KourierTerm.CHALLENGE_MOVE.id();
    private static final UUID RETRACT = KourierTerm.RETRACT_MOVE.id();
    private static final UUID CHOOSE = KourierTerm.CHOOSE_DISPOSITION.id();
    private static final UUID ARCHIVE = KourierTerm.ARCHIVE_MAIL.id();
    private static final UUID REPLY = KourierTerm.REPLY_NEEDED.id();
    private static final UUID SURFACE = KourierTerm.SURFACE_TO_CURATOR.id();
    private static final UUID SETTLE = KourierTerm.SETTLE_THREAD.id();
    private static final UUID ANOTHER = KourierTerm.ANOTHER_ROUND.id();

    private static EvreteTurnPolicy policy;
    private static List<Commit> settled;
    private static Commit launch;
    private static UUID kourier;

    @BeforeAll
    static void open() {
        policy = new EvreteTurnPolicy(Set.of(GoldenKouriers.service(CURATOR)));
        settled = GoldenKouriers.settled();
        launch = settled.get(0);
        kourier = launch.kourier();
    }

    @AfterAll
    static void close() {
        policy.close();
    }

    /** One move by a golden service on a target, written after the given commits. */
    private static Commit bundle(String service, List<Commit> priors, UUID target, UUID move, UUID value,
                                 byte[] grounds) {
        UUID author = GoldenKouriers.service(service);
        long time = 0;
        List<UUID> read = new ArrayList<>();
        for (Commit prior : priors) {
            time = Math.max(time, prior.time());
            read.add(prior.id());
        }
        return new CommitBuilder(kourier, author, MODULE, time + 1, priors)
                .semantic(recommendation(service, target, move, value), KourierPattern.RECOMMENDATION, target,
                        move, CHOOSE, KourierTerm.CONCEPT_SELECTION.id(), value,
                        KourierTerm.GROUND_NOT_APPLICABLE.id(), KourierTerm.AES_256_GCM_CIPHER.id(), grounds,
                        read, List.of())
                .seal(GoldenKouriers.key(service));
    }

    private static Commit assertion(String service, UUID value) {
        return bundle(service, List.of(launch), kourier, ASSERT, value, new byte[0]);
    }

    private static UUID recommendation(String service, UUID target, UUID move, UUID value) {
        return MailKourier.recommendationId(kourier, GoldenKouriers.service(service), target, move, CHOOSE, value);
    }

    /** The routing decision the golden kernel recorded at the close of a round. */
    private static UUID recorded(long round) {
        KourierView.Entry close = KourierView.of(settled).history(MailKourier.roundCloseId(kourier, round))
                .getLast();
        return Ids.uuid(close.field(KourierPattern.ROUND_CLOSE, "Routing decision").getPublicId());
    }

    @Test
    void twoDisagreeingAssertionsGoToTheCuratorAsTheGoldenRoundCloseRecords() {
        List<Commit> midRound = GoldenKouriers.midRound();
        Routing routing = policy.route(midRound.subList(0, 1), midRound.subList(1, 3));

        assertEquals(SURFACE, routing.decision());
        assertEquals(recorded(1), routing.decision());
        assertEquals(List.of(recommendation(SCORING, kourier, ASSERT, ARCHIVE),
                recommendation(LANGUAGE, kourier, ASSERT, REPLY)), routing.ordered(),
                "with equal agreement the scored recommendation comes before the unscored one");
    }

    @Test
    void oneUnchallengedAssertionGoesToTheCurator() {
        Routing routing = policy.route(List.of(launch), List.of(settled.get(1)));

        assertEquals(SURFACE, routing.decision());
        assertEquals(1, routing.ordered().size());
    }

    @Test
    void aRoundWhoseOnlyBundleIsTheCuratorsConcessionSettlesTheThread() {
        Routing routing = policy.route(settled.subList(0, 4), List.of(settled.get(4)));

        assertEquals(SETTLE, routing.decision());
        assertEquals(recorded(2), routing.decision());
        assertEquals(List.of(recommendation(CURATOR, recommendation(LANGUAGE, kourier, ASSERT, REPLY), CONCEDE,
                REPLY)), routing.ordered());
    }

    @Test
    void aRoundWithNoBundlesGoesToTheCurator() {
        Routing routing = policy.route(List.of(launch), List.of());

        assertEquals(SURFACE, routing.decision());
        assertEquals(List.of(), routing.ordered());
    }

    @Test
    void aConcessionBesideAnotherBundleGoesToTheCurator() {
        Commit late = bundle(ADAPTER, settled.subList(3, 4), kourier, ASSERT, ARCHIVE, new byte[0]);
        Routing routing = policy.route(settled.subList(0, 4), List.of(settled.get(4), late));

        assertEquals(SURFACE, routing.decision());
        assertEquals(recommendation(CURATOR, recommendation(LANGUAGE, kourier, ASSERT, REPLY), CONCEDE, REPLY),
                routing.ordered().get(0), "the curator's move comes before a service's");
    }

    @Test
    void aConcessionByAServiceThatIsNotTheCuratorDoesNotSettle() {
        Commit concession = bundle(SCORING, settled.subList(3, 4),
                recommendation(LANGUAGE, kourier, ASSERT, REPLY), CONCEDE, REPLY, new byte[0]);

        assertEquals(SURFACE, policy.route(settled.subList(0, 4), List.of(concession)).decision());
    }

    @Test
    void theCuratorsChallengeAsksTheServicesAgain() {
        Commit challenge = bundle(CURATOR, settled.subList(3, 4),
                recommendation(SCORING, kourier, ASSERT, ARCHIVE), CHALLENGE, ARCHIVE, new byte[0]);

        assertEquals(ANOTHER, policy.route(settled.subList(0, 4), List.of(challenge)).decision());
    }

    /** The curator's bundle after round one that retracts the recommendations given. */
    private static Commit curatorRetraction(List<UUID> targets, List<UUID> values) {
        Commit close = settled.get(3);
        CommitBuilder builder = new CommitBuilder(kourier, GoldenKouriers.service(CURATOR), MODULE,
                close.time() + 1, List.of(close));
        for (int i = 0; i < targets.size(); i++) {
            builder.semantic(recommendation(CURATOR, targets.get(i), RETRACT, values.get(i)),
                    KourierPattern.RECOMMENDATION, targets.get(i),
                    RETRACT, CHOOSE, KourierTerm.CONCEPT_SELECTION.id(), values.get(i),
                    KourierTerm.GROUND_NOT_APPLICABLE.id(), KourierTerm.AES_256_GCM_CIPHER.id(), new byte[0],
                    List.of(close.id()), List.of());
        }
        return builder.seal(GoldenKouriers.key(CURATOR));
    }

    @Test
    void theCuratorsRetractionThatLeavesNoAssertionStandingClosesTheThread() {
        Commit retraction = curatorRetraction(
                List.of(recommendation(SCORING, kourier, ASSERT, ARCHIVE),
                        recommendation(LANGUAGE, kourier, ASSERT, REPLY)),
                List.of(ARCHIVE, REPLY));

        assertEquals(KourierTerm.CLOSE_THREAD.id(),
                policy.route(settled.subList(0, 4), List.of(retraction)).decision());
    }

    @Test
    void theCuratorsRetractionThatLeavesAnAssertionStandingGoesToTheCurator() {
        Commit retraction = curatorRetraction(
                List.of(recommendation(SCORING, kourier, ASSERT, ARCHIVE)), List.of(ARCHIVE));

        assertEquals(SURFACE, policy.route(settled.subList(0, 4), List.of(retraction)).decision());
    }

    @Test
    void aServicesRetractionOfAnotherServicesAssertionDoesNotCloseTheThread() {
        Commit close = settled.get(3);
        Commit retraction = bundle(SCORING, List.of(close), recommendation(LANGUAGE, kourier, ASSERT, REPLY),
                RETRACT, REPLY, new byte[0]);
        Commit own = bundle(SCORING, List.of(retraction), recommendation(SCORING, kourier, ASSERT, ARCHIVE),
                RETRACT, ARCHIVE, new byte[0]);
        List<Commit> before = new ArrayList<>(settled.subList(0, 4));
        before.add(retraction);

        assertEquals(SURFACE, policy.route(before, List.of(own)).decision());
    }

    @Test
    void theSameInputsGiveTheSameRoutingAndOrderWhateverTheOrderOfTheBundles() {
        Commit archive = settled.get(1);
        Commit reply = settled.get(2);
        Commit second = assertion(ADAPTER, REPLY);
        Commit third = assertion(CURATOR, ARCHIVE);
        List<List<Commit>> orders = List.of(
                List.of(archive, reply, second, third), List.of(third, second, reply, archive),
                List.of(reply, third, archive, second), List.of(second, archive, third, reply),
                List.of(reply, archive, second, third), List.of(third, archive, reply, second));

        Routing expected = policy.route(List.of(launch), orders.get(0));
        for (List<Commit> order : orders) {
            for (int run = 0; run < 5; run++) {
                assertEquals(expected, policy.route(List.of(launch), order));
            }
        }
        try (EvreteTurnPolicy another = new EvreteTurnPolicy(Set.of(GoldenKouriers.service(CURATOR)))) {
            assertEquals(expected, another.route(List.of(launch), orders.get(1)));
        }

        UUID first = recommendation(ADAPTER, kourier, ASSERT, REPLY);
        UUID other = recommendation(LANGUAGE, kourier, ASSERT, REPLY);
        List<UUID> agreed = new ArrayList<>(List.of(first, other));
        agreed.sort((a, b) -> Arrays.compareUnsigned(Ids.raw(a), Ids.raw(b)));
        assertEquals(SURFACE, expected.decision());
        assertEquals(List.of(recommendation(CURATOR, kourier, ASSERT, ARCHIVE),
                recommendation(SCORING, kourier, ASSERT, ARCHIVE), agreed.get(0), agreed.get(1)),
                expected.ordered(),
                "the curator's first; each value has two services, so the scored one, then the others by UUID");
    }

    @Test
    void aRetractedRecommendationComesLast() {
        Commit archive = settled.get(1);
        Commit reply = settled.get(2);
        UUID archived = recommendation(SCORING, kourier, ASSERT, ARCHIVE);
        Commit retraction = bundle(SCORING, List.of(archive), archived, RETRACT, ARCHIVE, new byte[0]);

        Routing routing = policy.route(List.of(launch), List.of(retraction, reply, archive));

        assertEquals(SURFACE, routing.decision());
        assertEquals(3, routing.ordered().size());
        assertEquals(recommendation(LANGUAGE, kourier, ASSERT, REPLY), routing.ordered().get(0));
        assertEquals(Set.of(archived, recommendation(SCORING, archived, RETRACT, ARCHIVE)),
                Set.copyOf(routing.ordered().subList(1, 3)));
    }

    @Test
    void theGroundsTextIsNotRead() {
        Commit unreadable = bundle(LANGUAGE, List.of(launch), kourier, ASSERT, REPLY,
                "not a ciphertext any key opens".getBytes(StandardCharsets.UTF_8));
        Commit golden = settled.get(2);
        assertNotEquals(golden.id().toString() + Arrays.toString(golden.contentHash()),
                unreadable.id().toString() + Arrays.toString(unreadable.contentHash()));

        assertEquals(policy.route(List.of(launch), List.of(settled.get(1), golden)),
                policy.route(List.of(launch), List.of(settled.get(1), unreadable)));
    }

    @Test
    void thePolicyWritesNothing() {
        List<Commit> commits = List.copyOf(settled.subList(0, 1));
        List<Commit> bundles = List.copyOf(settled.subList(1, 3));
        byte[] commitsBefore = KourierFile.bytes(commits);
        byte[] bundlesBefore = KourierFile.bytes(settled.subList(0, 3));

        Routing routing = policy.route(commits, bundles);

        assertEquals(List.of(settled.get(0)), commits);
        assertEquals(List.of(settled.get(1), settled.get(2)), bundles);
        assertArrayEquals(commitsBefore, KourierFile.bytes(commits));
        assertArrayEquals(bundlesBefore, KourierFile.bytes(settled.subList(0, 3)));
        Set<UUID> written = Set.of(recommendation(SCORING, kourier, ASSERT, ARCHIVE),
                recommendation(LANGUAGE, kourier, ASSERT, REPLY));
        assertEquals(written, Set.copyOf(routing.ordered()),
                "the routing names the round's recommendations and nothing new");
        assertTrue(Set.of(SURFACE, SETTLE, ANOTHER).contains(routing.decision()));
    }

    @Test
    void thePolicyIdentifierIsStable() {
        assertEquals(TurnRules.ID, policy.policy());
        assertEquals(Ids.t5(Ids.STARTER_SET, "Kourier Evrete turn policy rules, version 0"), policy.policy());
        try (EvreteTurnPolicy another = new EvreteTurnPolicy(Set.of())) {
            assertEquals(policy.policy(), another.policy());
        }
    }
}
