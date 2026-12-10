package network.ike.kourier.runner;

/**
 * When in a pass a station on the node is shown a kourier.
 */
public enum Phase {
    /** Stations that write bundles, such as scoring and language. They run first, blind to each other. */
    CONTRIBUTE,
    /** Stations that close a round: the kernel. They run only on a kourier that is quiet. */
    CLOSE,
    /** Stations that carry out a settled disposition: the effector. They run last. */
    EFFECT
}
