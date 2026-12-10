/**
 * The Evrete turn policy: the rule pack that, at the close of a round, orders the round's
 * recommendations and chooses between another round, surfacing to the curator and settling.
 *
 * <p>{@link network.ike.kourier.policy.RoundFacts} turns a round into plain facts,
 * {@link network.ike.kourier.policy.TurnRules} holds the rules, and
 * {@link network.ike.kourier.policy.EvreteTurnPolicy} runs them as a
 * {@link network.ike.kourier.api.TurnPolicy}. Nothing here reads grounds text and nothing here
 * writes.
 */
package network.ike.kourier.policy;
