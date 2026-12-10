package network.ike.kourier.dashboard;

/**
 * What the dashboard knows of one node.
 */
public enum NodeState {

    /** The node is there and not running. */
    STOPPED("Stopped"),
    /** The node is running. */
    RUNNING("Running"),
    /** The node was there when its machine last answered, and the software there no longer answers. */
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
}
