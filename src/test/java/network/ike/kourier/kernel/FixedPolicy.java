package network.ike.kourier.kernel;

import network.ike.kourier.Commit;
import network.ike.kourier.Ids;
import network.ike.kourier.api.TurnPolicy;
import network.ike.kourier.golden.GoldenKouriers;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * A turn policy that gives every round the routing it was made with, and keeps what it was
 * shown so a test can see what the kernel asked.
 */
final class FixedPolicy implements TurnPolicy {

    /** The rule source this policy names: no rules, one answer. */
    static final UUID POLICY = Ids.t5(GoldenKouriers.NAMESPACE, "Kernel test fixed policy");

    private final Routing routing;
    private final List<List<Commit>> shownCommits = new ArrayList<>();
    private final List<List<Commit>> shownBundles = new ArrayList<>();

    /**
     * Creates the policy.
     *
     * @param decision the Routing decision concept it returns for every round
     * @param ordered  the recommendation order it returns for every round
     */
    FixedPolicy(UUID decision, List<UUID> ordered) {
        this.routing = new Routing(decision, ordered);
    }

    /**
     * The policy's version.
     *
     * @return the UUID of this policy's rule source
     */
    @Override
    public UUID policy() {
        return POLICY;
    }

    /**
     * Keeps what it is shown and returns the routing it was made with.
     *
     * @param commits the kourier's commits before the round's bundles
     * @param bundles the legal bundles of the round
     * @return the fixed routing
     */
    @Override
    public Routing route(List<Commit> commits, List<Commit> bundles) {
        shownCommits.add(List.copyOf(commits));
        shownBundles.add(List.copyOf(bundles));
        return routing;
    }

    /**
     * The commits before the round's bundles, as the kernel gave them, one list for each call.
     *
     * @return the commits of each call, in call order
     */
    List<List<Commit>> shownCommits() {
        return shownCommits;
    }

    /**
     * The legal bundles, as the kernel gave them, one list for each call.
     *
     * @return the bundles of each call, in call order
     */
    List<List<Commit>> shownBundles() {
        return shownBundles;
    }
}
