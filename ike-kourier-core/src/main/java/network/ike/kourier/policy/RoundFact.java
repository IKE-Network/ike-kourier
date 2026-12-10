package network.ike.kourier.policy;

/**
 * A fact for the rules: the round as a whole.
 *
 * @param bundles            the number of legal bundles in the round
 * @param standingAssertions the number of Assert moves in the whole kourier, this round's
 *                           bundles included, that still stand: the move is not in a
 *                           side-logged bundle, and neither its own service nor a curator
 *                           service retracted or superseded it
 */
public record RoundFact(int bundles, int standingAssertions) {
}
