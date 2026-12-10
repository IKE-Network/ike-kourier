package network.ike.kourier.policy;

import network.ike.kourier.Ids;
import network.ike.kourier.KourierTerm;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * What the rules conclude about one round. It is inserted with the round's facts, and the rules
 * write their conclusions to it: the routing decisions they propose and, for each pair of
 * recommendations, which one comes first.
 *
 * <p>The result does not depend on the order in which rules fire. Among the proposed decisions
 * the one with the highest precedence is the routing: Settle thread over Another round over
 * Surface to curator. A recommendation's place is the number of recommendations the rules put
 * before it.
 */
public final class RoundOutcome {

    private KourierTerm decision;
    private final Map<UUID, Integer> preceded = new HashMap<>();

    /**
     * Creates an outcome with no conclusions.
     */
    public RoundOutcome() {
    }

    /**
     * Proposes a routing decision. The proposal with the highest precedence stands.
     *
     * @param proposed Another round, Surface to curator or Settle thread
     * @throws IllegalArgumentException if the concept is not a routing decision
     */
    public synchronized void propose(KourierTerm proposed) {
        int precedence = precedence(proposed);
        if (decision == null || precedence > precedence(decision)) {
            decision = proposed;
        }
    }

    /**
     * Records that one recommendation comes before another.
     *
     * @param first  the preferred recommendation
     * @param second the recommendation it comes before
     */
    public synchronized void prefer(RecommendationFact first, RecommendationFact second) {
        preceded.merge(second.semantic(), 1, Integer::sum);
    }

    /**
     * The routing decision the rules chose.
     *
     * @return the Routing decision concept
     * @throws IllegalStateException if no rule proposed a decision
     */
    public synchronized KourierTerm decision() {
        if (decision == null) {
            throw new IllegalStateException("No rule proposed a routing decision.");
        }
        return decision;
    }

    /**
     * The recommendations in the order the rules chose.
     *
     * @param recommendations the round's recommendation facts
     * @return their semantic UUIDs, most preferred first
     */
    public synchronized List<UUID> ordered(Collection<RecommendationFact> recommendations) {
        List<UUID> result = new ArrayList<>();
        for (RecommendationFact recommendation : recommendations) {
            result.add(recommendation.semantic());
        }
        result.sort((a, b) -> {
            int byPlace = Integer.compare(preceded.getOrDefault(a, 0), preceded.getOrDefault(b, 0));
            return byPlace != 0 ? byPlace : Arrays.compareUnsigned(Ids.raw(a), Ids.raw(b));
        });
        return List.copyOf(result);
    }

    private static int precedence(KourierTerm routing) {
        return switch (routing) {
            case SURFACE_TO_CURATOR -> 0;
            case ANOTHER_ROUND -> 1;
            case SETTLE_THREAD -> 2;
            case CLOSE_THREAD -> 3;
            default -> throw new IllegalArgumentException(routing + " is not a routing decision.");
        };
    }
}
