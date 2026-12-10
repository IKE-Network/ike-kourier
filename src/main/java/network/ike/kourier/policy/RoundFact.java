package network.ike.kourier.policy;

/**
 * A fact for the rules: the round as a whole.
 *
 * @param bundles the number of legal bundles in the round
 */
public record RoundFact(int bundles) {
}
