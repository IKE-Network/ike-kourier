package network.ike.kourier.kernel;

/**
 * Why the kernel side-logs a bundle. A bundle is checked against the rules in the order of
 * these constants, and the first rule it breaks is its refusal.
 */
public enum Refusal {

    /** The bundle's author has no Station capability in the registry for the kourier's request. */
    UNKNOWN_STATION,

    /** The bundle makes a dialog move that its author's Station capability does not admit. */
    MOVE_NOT_ADMITTED,

    /**
     * The bundle makes a concede, challenge, defend, retract or refine move whose target is not
     * a recommendation.
     */
    TARGET_NOT_A_RECOMMENDATION,

    /**
     * The bundle makes a move whose target is neither the kourier's envelope nor a
     * recommendation that counts in the commits the bundle read.
     */
    TARGET_NOT_READ,

    /** An earlier cast bundle by the same station has the same prior commits. */
    SAME_PRIOR_COMMITS
}
