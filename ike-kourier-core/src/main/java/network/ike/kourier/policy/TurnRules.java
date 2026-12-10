package network.ike.kourier.policy;

import network.ike.kourier.Ids;
import network.ike.kourier.KourierTerm;
import org.evrete.KnowledgeService;
import org.evrete.api.Knowledge;
import org.evrete.api.RhsContext;

import java.util.Arrays;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * The turn policy's rules, written with Evrete's Java rule builder.
 *
 * <p>The rules read {@link RoundFact}, {@link BundleFact} and {@link RecommendationFact} facts and
 * write their conclusions to the one {@link RoundOutcome} fact of the session. Every condition is
 * a Java predicate over whole facts, so Evrete reflects on no fact class and compiles no source.
 *
 * <p>Routing, version 0:
 * <ul>
 *   <li>A round goes to the curator unless another rule says otherwise. This covers a round with
 *       no bundles, one unchallenged assertion and assertions that disagree: the owner ratifies
 *       every disposition.</li>
 *   <li>A standing Challenge move by the curator asks the services again.</li>
 *   <li>A round whose only bundle is the curator's concession settles the thread.</li>
 *   <li>A round whose only bundle is the curator's retraction, after which no assertion in the
 *       kourier stands, closes the thread without a settled assertion.</li>
 * </ul>
 *
 * <p>Order, most preferred first: a standing recommendation before a withdrawn one, the
 * curator's before a service's, the one more services agree on, the higher Calibrated
 * probability with a scored recommendation before an unscored one, and last the lesser semantic
 * UUID.
 */
public final class TurnRules {

    /** The UUID of this rule pack. It changes when the rules change. */
    public static final UUID ID = Ids.t5(Ids.STARTER_SET, "Kourier Evrete turn policy rules, version 0");

    private static final String ROUND = "$round";
    private static final String BUNDLE = "$bundle";
    private static final String OUTCOME = "$outcome";
    private static final String MOVE = "$move";
    private static final String FIRST = "$first";
    private static final String SECOND = "$second";

    private TurnRules() {
    }

    /**
     * Builds the rule pack.
     *
     * @param service the Evrete service the knowledge belongs to
     * @return the knowledge, ready to open sessions
     */
    public static Knowledge knowledge(KnowledgeService service) {
        return service.newKnowledge("Kourier turn policy rules, version 0")
                .builder()

                .newRule("A round goes to the curator unless another rule says otherwise")
                .forEach(ROUND, RoundFact.class, OUTCOME, RoundOutcome.class)
                .execute(propose(KourierTerm.SURFACE_TO_CURATOR))

                .newRule("The curator's standing challenge asks the services again")
                .forEach(MOVE, RecommendationFact.class, OUTCOME, RoundOutcome.class)
                .where((Object[] facts) -> curatorChallenge((RecommendationFact) facts[0]), MOVE)
                .execute(propose(KourierTerm.ANOTHER_ROUND))

                .newRule("A round whose only bundle is the curator's concession settles the thread")
                .forEach(ROUND, RoundFact.class, BUNDLE, BundleFact.class, OUTCOME, RoundOutcome.class)
                .where((Object[] facts) -> ((RoundFact) facts[0]).bundles() == 1
                        && ((BundleFact) facts[1]).curatorConcession(), ROUND, BUNDLE)
                .execute(propose(KourierTerm.SETTLE_THREAD))

                .newRule("The curator's retraction that leaves no assertion standing closes the thread")
                .forEach(ROUND, RoundFact.class, BUNDLE, BundleFact.class, OUTCOME, RoundOutcome.class)
                .where((Object[] facts) -> ((RoundFact) facts[0]).bundles() == 1
                        && ((RoundFact) facts[0]).standingAssertions() == 0
                        && ((BundleFact) facts[1]).curatorRetraction(), ROUND, BUNDLE)
                .execute(propose(KourierTerm.CLOSE_THREAD))

                .newRule("A standing recommendation comes before a withdrawn one")
                .forEach(FIRST, RecommendationFact.class, SECOND, RecommendationFact.class,
                        OUTCOME, RoundOutcome.class)
                .where(pair((first, second) -> first.standing() && !second.standing()), FIRST, SECOND)
                .execute(TurnRules::prefer)

                .newRule("The curator's recommendation comes before a service's")
                .forEach(FIRST, RecommendationFact.class, SECOND, RecommendationFact.class,
                        OUTCOME, RoundOutcome.class)
                .where(pair((first, second) -> first.standing() == second.standing()
                        && first.byCurator() && !second.byCurator()), FIRST, SECOND)
                .execute(TurnRules::prefer)

                .newRule("The recommendation more services agree on comes first")
                .forEach(FIRST, RecommendationFact.class, SECOND, RecommendationFact.class,
                        OUTCOME, RoundOutcome.class)
                .where(pair((first, second) -> first.standing() == second.standing()
                        && first.byCurator() == second.byCurator()
                        && first.agreement() > second.agreement()), FIRST, SECOND)
                .execute(TurnRules::prefer)

                .newRule("The recommendation with the higher score comes first")
                .forEach(FIRST, RecommendationFact.class, SECOND, RecommendationFact.class,
                        OUTCOME, RoundOutcome.class)
                .where(pair((first, second) -> first.standing() == second.standing()
                        && first.byCurator() == second.byCurator()
                        && first.agreement() == second.agreement()
                        && first.score() > second.score()), FIRST, SECOND)
                .execute(TurnRules::prefer)

                .newRule("Between equals the lesser semantic UUID comes first")
                .forEach(FIRST, RecommendationFact.class, SECOND, RecommendationFact.class,
                        OUTCOME, RoundOutcome.class)
                .where(pair((first, second) -> first.standing() == second.standing()
                        && first.byCurator() == second.byCurator()
                        && first.agreement() == second.agreement()
                        && first.score() == second.score()
                        && Arrays.compareUnsigned(Ids.raw(first.semantic()), Ids.raw(second.semantic())) < 0),
                        FIRST, SECOND)
                .execute(TurnRules::prefer)

                .build();
    }

    private static boolean curatorChallenge(RecommendationFact move) {
        return move.byCurator() && move.standing() && move.move().equals(KourierTerm.CHALLENGE_MOVE.id());
    }

    private static Predicate<Object[]> pair(BiPredicate<RecommendationFact, RecommendationFact> condition) {
        return (Object[] facts) -> condition.test((RecommendationFact) facts[0], (RecommendationFact) facts[1]);
    }

    private static Consumer<RhsContext> propose(KourierTerm routing) {
        return (RhsContext context) -> context.<RoundOutcome>get(OUTCOME).propose(routing);
    }

    private static void prefer(RhsContext context) {
        RoundOutcome outcome = context.get(OUTCOME);
        RecommendationFact first = context.get(FIRST);
        RecommendationFact second = context.get(SECOND);
        outcome.prefer(first, second);
    }
}
