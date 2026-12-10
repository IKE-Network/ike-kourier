package network.ike.kourier.dashboard;

/**
 * What a person can do to the node of a machine, and in which states of the node each makes sense.
 */
public enum NodeAction {

    /** Builds and installs the node from the source on that machine; a reinstall where one is installed. */
    INSTALL("Install", "Installing"),
    /** Creates the node's folder, keys and settings. */
    INITIALISE("Initialise", "Initialising"),
    /** Starts the node. */
    START("Start", "Starting"),
    /** Stops the node. */
    STOP("Stop", "Stopping"),
    /** Reads the machine again now. */
    REFRESH("Refresh", "Reading"),
    /** Puts one invented example kourier into the node; a developer option. */
    LAUNCH_EXAMPLE("Add an example kourier", "Adding an example kourier");

    private final String label;
    private final String under;

    NodeAction(String label, String under) {
        this.label = label;
        this.under = under;
    }

    /**
     * The words on the action's button for a node in a state: Install becomes Reinstall where a
     * node is already installed.
     *
     * @param state the node's state
     * @return the label
     */
    public String label(NodeState state) {
        return this == INSTALL && reinstalls(state) ? "Reinstall" : label;
    }

    /**
     * What the machine's row says while the action is under way.
     *
     * @return the words, such as "Installing"
     */
    public String underWay() {
        return under;
    }

    /**
     * Whether the action makes sense for a node in a state.
     *
     * @param state the node's state
     * @return whether it may be offered
     */
    public boolean allowedIn(NodeState state) {
        return switch (this) {
            case INSTALL -> state == NodeState.NOT_INSTALLED || reinstalls(state);
            case INITIALISE -> state == NodeState.NOT_INITIALISED;
            case START -> state == NodeState.STOPPED;
            case STOP -> state == NodeState.RUNNING;
            case REFRESH -> true;
            case LAUNCH_EXAMPLE -> state == NodeState.STOPPED || state == NodeState.RUNNING;
        };
    }

    /**
     * Whether the action is asked about first, in a dialog that names the machine.
     *
     * @param state the node's state
     * @return whether to ask
     */
    public boolean confirmedIn(NodeState state) {
        return this == STOP || (this == INSTALL && reinstalls(state));
    }

    private static boolean reinstalls(NodeState state) {
        return state.answered() || state == NodeState.FAILED;
    }
}
