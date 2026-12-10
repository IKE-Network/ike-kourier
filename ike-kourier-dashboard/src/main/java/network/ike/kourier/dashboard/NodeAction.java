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
    LAUNCH_EXAMPLE("Add an example kourier", "Adding an example kourier"),

    /** Launches the test agent whose hop budget is one, which the node sets aside. */
    LAUNCH_FAILSAFE("Failsafe agent", "Launching the failsafe agent"),

    /** Launches the test agent whose message asks the owner for an approval. */
    LAUNCH_APPROVAL("Agent for approval", "Launching the agent for approval"),

    /** Launches the test agent whose message asks nothing of the owner. */
    LAUNCH_INFORMATION("Agent for information only", "Launching the agent for information only"),

    /** Launches the test agent whose message is junk. */
    LAUNCH_JUNK("Agent with junk", "Launching the agent with junk"),

    /** Launches the test agent whose message is urgent. */
    LAUNCH_CRITICAL("Agent with critical information", "Launching the agent with critical information");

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
            case LAUNCH_EXAMPLE, LAUNCH_FAILSAFE, LAUNCH_APPROVAL, LAUNCH_INFORMATION, LAUNCH_JUNK,
                 LAUNCH_CRITICAL -> state == NodeState.STOPPED || state == NodeState.RUNNING;
        };
    }

    /**
     * Whether the action is asked about first, in a dialog that names the machine.
     *
     * @param state the node's state
     * @return whether to ask
     */
    /**
     * The word of the test agent this action launches, as the node's command takes it.
     *
     * @return the word, or empty for an action that launches no test agent
     */
    public java.util.Optional<String> testAgent() {
        return java.util.Optional.ofNullable(switch (this) {
            case LAUNCH_FAILSAFE -> "failsafe";
            case LAUNCH_APPROVAL -> "approval";
            case LAUNCH_INFORMATION -> "information";
            case LAUNCH_JUNK -> "junk";
            case LAUNCH_CRITICAL -> "critical";
            case INSTALL, INITIALISE, START, STOP, REFRESH, LAUNCH_EXAMPLE -> null;
        });
    }

    public boolean confirmedIn(NodeState state) {
        return this == STOP || (this == INSTALL && reinstalls(state));
    }

    private static boolean reinstalls(NodeState state) {
        return state.answered() || state == NodeState.FAILED;
    }
}
