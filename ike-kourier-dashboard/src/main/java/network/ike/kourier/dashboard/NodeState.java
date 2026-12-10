package network.ike.kourier.dashboard;

/**
 * What the dashboard knows of the node on one machine.
 */
public enum NodeState {

    /** Not read yet. */
    CHECKING("Checking"),
    /** The machine does not answer. */
    UNREACHABLE("Unreachable"),
    /** The machine answers and has no node. */
    NOT_INSTALLED("Not installed"),
    /** The node is installed and has no folder, keys and settings yet. */
    NOT_INITIALISED("Not initialised"),
    /** The node is ready and not running. */
    STOPPED("Stopped"),
    /** The node is running. */
    RUNNING("Running"),
    /** The node is installed and its state could not be read. */
    FAILED("Not answering");

    private final String words;

    NodeState(String words) {
        this.words = words;
    }

    /**
     * The state as a person reads it.
     *
     * @return the words
     */
    public String words() {
        return words;
    }

    /**
     * Whether a node is installed and has answered for itself in this state.
     *
     * @return whether the node's status is known
     */
    public boolean answered() {
        return this == NOT_INITIALISED || this == STOPPED || this == RUNNING;
    }
}
