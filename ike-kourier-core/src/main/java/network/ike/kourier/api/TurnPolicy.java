package network.ike.kourier.api;

import network.ike.kourier.Commit;

import java.util.List;
import java.util.UUID;

/**
 * Chooses what comes next at the close of a round. Workstream: Evrete turn policy.
 *
 * <p>The turn policy orders and selects. It never writes: the kernel writes the Round close
 * with the decision the policy returns.
 */
public interface TurnPolicy {

    /**
     * The policy's choice for one round.
     *
     * @param decision the Routing decision concept: Another round, Surface to curator or Settle
     *                 thread
     * @param ordered  the round's recommendation semantics, most preferred first
     */
    record Routing(UUID decision, List<UUID> ordered) {
    }

    /**
     * The policy's version, written to the envelope's Governing policy field so that a replay
     * uses the same rules.
     *
     * @return the UUID of the rule source the policy runs
     */
    UUID policy();

    /**
     * Routes one round.
     *
     * @param commits the kourier's commits before the round's bundles, in canonical order
     * @param bundles the legal bundles of the round, one commit each
     * @return the routing
     */
    Routing route(List<Commit> commits, List<Commit> bundles);
}
