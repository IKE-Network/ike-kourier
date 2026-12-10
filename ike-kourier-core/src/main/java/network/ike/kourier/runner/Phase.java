package network.ike.kourier.runner;

/**
 * When in a pass a service on the station is shown a kourier.
 */
public enum Phase {
    /** Services that write bundles, such as scoring and language. They run first, blind to each other. */
    CONTRIBUTE,
    /** Services that close a round: the kernel. They run only on a kourier that is quiet. */
    CLOSE,
    /** Services that carry out a settled disposition: the effector. They run last. */
    EFFECT
}
