package network.ike.kourier.dashboard;

/**
 * The commands of a node that the dashboard runs, each by the word the node's command takes.
 */
public enum NodeCommand {

    /** The node's state, as one JSON object. */
    STATUS("status", 0),
    /** The kouriers the node holds, as a JSON array. */
    KOURIERS("kouriers", 0),
    /** The chain of one kourier, as text. */
    SHOW("show", 1),
    /** Creates the node's folder, keys and settings. */
    INIT("init", 0),
    /** Installs and starts the node's background service. */
    START("start", 0),
    /** Stops the node's background service. */
    STOP("stop", 0),
    /** Puts one invented example kourier into the node. */
    LAUNCH_EXAMPLE("launch-example", 0),

    /** Puts one standard test agent into the node; its argument is the agent's word. */
    LAUNCH_TEST("launch-test", 1);

    private final String word;
    private final int arguments;

    NodeCommand(String word, int arguments) {
        this.word = word;
        this.arguments = arguments;
    }

    /**
     * The word the node's command takes.
     *
     * @return the word
     */
    public String word() {
        return word;
    }

    /**
     * How many arguments follow the word.
     *
     * @return the number of arguments
     */
    public int arguments() {
        return arguments;
    }
}
