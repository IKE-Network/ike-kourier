package network.ike.kourier.policy;

import java.util.UUID;

/**
 * A fact for the rules: one recommendation written in the round. It holds what a recommendation
 * says in the clear. The grounds text is encrypted and is not here.
 *
 * @param semantic  the Recommendation semantic's UUID
 * @param station   the station that wrote it
 * @param move      the Dialog move concept
 * @param operation the Recommended operation concept
 * @param value     the recommended value
 * @param target    the component the move is about: the kourier for an assertion, a
 *                  recommendation for a move about another move
 * @param byCurator whether the station is a curator station
 * @param standing  whether the recommendation still puts its value forward: it is not a Retract
 *                  move, and its own station neither retracted nor superseded it in this round
 * @param agreement the number of stations in the round whose standing recommendations make the
 *                  same move with the same operation and value on the same target, this one
 *                  included
 * @param score     the highest Calibrated probability score recorded for the recommendation, or
 *                  {@link #UNSCORED} when it has none
 */
public record RecommendationFact(UUID semantic, UUID station, UUID move, UUID operation, UUID value, UUID target,
                                 boolean byCurator, boolean standing, int agreement, float score) {

    /** The score of a recommendation that no station has scored. It is below every probability. */
    public static final float UNSCORED = -1.0f;
}
