package network.ike.kourier.kernel;

import network.ike.kourier.Commit;

import java.util.List;

/**
 * One round as the kernel judges it before it asks the turn policy: the round's number, the
 * commits that came before its bundles, the bundles that are legal and the bundles that are not.
 *
 * @param number     the round number, from one
 * @param before     the kourier's commits before the round's bundles, in canonical order
 * @param cast       the legal bundles of the round, in canonical order
 * @param sideLogged the bundles that are not legal, in canonical order, each with the rule it
 *                   breaks
 * @param priors     the commits the Round close is written after: the round's bundles and every
 *                   other head of the kourier, in canonical order
 */
public record Round(long number, List<Commit> before, List<Commit> cast, List<SideLogged> sideLogged,
                    List<Commit> priors) {

    /**
     * A bundle that is not legal.
     *
     * @param bundle  the bundle's commit
     * @param refusal the first rule the bundle breaks
     */
    public record SideLogged(Commit bundle, Refusal refusal) {
    }

    /**
     * Creates a round whose lists cannot be changed.
     *
     * @param number     the round number, from one
     * @param before     the commits before the round's bundles
     * @param cast       the legal bundles
     * @param sideLogged the bundles that are not legal
     * @param priors     the commits the Round close is written after
     */
    public Round {
        before = List.copyOf(before);
        cast = List.copyOf(cast);
        sideLogged = List.copyOf(sideLogged);
        priors = List.copyOf(priors);
    }
}
