package network.ike.kourier.policy;

import network.ike.kourier.Commit;
import network.ike.kourier.api.TurnPolicy;
import org.evrete.KnowledgeService;
import org.evrete.api.Knowledge;
import org.evrete.api.StatelessSession;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The turn policy whose decisions are made by the Evrete rules of {@link TurnRules}.
 *
 * <p>Each call to {@link #route(List, List)} reads the round into plain facts, opens a new
 * stateless session, fires the rules and returns what they concluded. The policy keeps no state
 * between rounds, holds no key, reads no grounds text and writes nothing: the same commits give
 * the same routing and the same order, whatever the order of the bundles.
 */
public final class EvreteTurnPolicy implements TurnPolicy, AutoCloseable {

    private final Set<UUID> curators;
    private final KnowledgeService service;
    private final Knowledge knowledge;

    /**
     * Creates the policy with its own Evrete service.
     *
     * @param curators the curator stations of the deployment, by concept UUID: the stations whose
     *                 Station kind in the registry is Curator station
     */
    public EvreteTurnPolicy(Set<UUID> curators) {
        this.curators = Set.copyOf(curators);
        this.service = new KnowledgeService();
        this.knowledge = TurnRules.knowledge(service);
    }

    /**
     * The policy's version, written to the envelope's Governing policy field.
     *
     * @return {@link TurnRules#ID}, the UUID of this rule pack
     */
    @Override
    public UUID policy() {
        return TurnRules.ID;
    }

    /**
     * Routes one round by firing the rules over its facts.
     *
     * @param commits the kourier's commits before the round's bundles, in canonical order
     * @param bundles the legal bundles of the round, one commit each, in any order
     * @return the routing decision and the round's recommendation semantics, most preferred first
     */
    @Override
    public Routing route(List<Commit> commits, List<Commit> bundles) {
        RoundFacts facts = RoundFacts.of(commits, bundles, curators);
        RoundOutcome outcome = new RoundOutcome();
        StatelessSession session = knowledge.newStatelessSession();
        session.insert(facts.round());
        session.insert(outcome);
        for (BundleFact bundle : facts.bundles()) {
            session.insert(bundle);
        }
        for (RecommendationFact recommendation : facts.recommendations()) {
            session.insert(recommendation);
        }
        session.fire();
        return new Routing(outcome.decision().id(), outcome.ordered(facts.recommendations()));
    }

    /**
     * Shuts down the policy's Evrete service and its threads.
     */
    @Override
    public void close() {
        service.shutdown();
    }
}
