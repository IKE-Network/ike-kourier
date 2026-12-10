package network.ike.kourier.dashboard;

import java.util.Optional;

/**
 * What a person can do to one machine or to one station on it, and where each makes sense.
 * {@link #INSTALL} and {@link #REFRESH} act on a machine; every other acts on a station.
 */
public enum StationAction {

    /** Builds and installs the station software from the source on that machine; a reinstall where it is installed. */
    INSTALL("Install", "Installing"),
    /** Reads the machine again now. */
    REFRESH("Refresh", "Reading"),
    /** Starts the station. */
    START("Start", "Starting"),
    /** Stops the station. */
    STOP("Stop", "Stopping"),
    /** Adds a station that exists to the fleet and gives the fleet its configuration. */
    JOIN("Add to the fleet", "Adding to the fleet"),
    /** Takes a station out of the fleet without deleting it, and gives the rest their configuration. */
    LEAVE("Take out of the fleet", "Taking out of the fleet"),
    /** Stops and deletes a station with its keys and kouriers. */
    REMOVE("Remove the station…", "Removing"),

    /** Launches the test agent whose hop budget is one, which the station sets aside. */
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

    StationAction(String label, String under) {
        this.label = label;
        this.under = under;
    }

    /**
     * The words on the action's button.
     *
     * @return the label
     */
    public String label() {
        return label;
    }

    /**
     * The words on the action's button for a machine in a state: Install becomes Reinstall where
     * the station software is already installed.
     *
     * @param state the machine's state
     * @return the label
     */
    public String label(MachineState state) {
        return this == INSTALL && state.softwareThere() ? "Reinstall" : label;
    }

    /**
     * What the row says while the action is under way.
     *
     * @return the words, such as "Installing"
     */
    public String underWay() {
        return under;
    }

    /**
     * Whether the action acts on a machine rather than on one station.
     *
     * @return whether it needs no station
     */
    public boolean ofMachine() {
        return this == INSTALL || this == REFRESH;
    }

    /**
     * Whether the action changes which stations the fleet has, so that the fleet's configuration is
     * given out again after it.
     *
     * @return whether it is {@link #JOIN}, {@link #LEAVE} or {@link #REMOVE}
     */
    public boolean ofFleet() {
        return this == JOIN || this == LEAVE || this == REMOVE;
    }

    /**
     * Whether an action on a machine makes sense for a machine in a state.
     *
     * @param state the machine's state
     * @return whether it may be offered; never for an action on a station
     */
    public boolean allowedOn(MachineState state) {
        return switch (this) {
            case INSTALL -> state == MachineState.NOT_INSTALLED || state.softwareThere();
            case REFRESH -> true;
            case START, STOP, JOIN, LEAVE, REMOVE, LAUNCH_FAILSAFE, LAUNCH_APPROVAL, LAUNCH_INFORMATION,
                 LAUNCH_JUNK, LAUNCH_CRITICAL -> false;
        };
    }

    /**
     * Whether an action on a station makes sense for a station as it is.
     *
     * @param status  the station's status
     * @param inFleet whether the station is in the fleet
     * @return whether it may be offered; never for an action on a machine
     */
    public boolean allowedFor(StationStatus status, boolean inFleet) {
        return switch (this) {
            case INSTALL, REFRESH -> false;
            case START -> !status.running();
            case STOP -> status.running();
            case JOIN -> !inFleet;
            case LEAVE -> inFleet;
            case REMOVE -> true;
            case LAUNCH_FAILSAFE, LAUNCH_APPROVAL, LAUNCH_INFORMATION, LAUNCH_JUNK, LAUNCH_CRITICAL ->
                    status.takesMail();
        };
    }

    /**
     * The word of the test agent this action launches, as the station's command takes it.
     *
     * @return the word, or empty for an action that launches no test agent
     */
    public Optional<String> testAgent() {
        return Optional.ofNullable(switch (this) {
            case LAUNCH_FAILSAFE -> "failsafe";
            case LAUNCH_APPROVAL -> "approval";
            case LAUNCH_INFORMATION -> "information";
            case LAUNCH_JUNK -> "junk";
            case LAUNCH_CRITICAL -> "critical";
            case INSTALL, REFRESH, START, STOP, JOIN, LEAVE, REMOVE -> null;
        });
    }

    /**
     * The action that launches the test agent a word names.
     *
     * @param word the agent's word: failsafe, approval, information, junk or critical
     * @return the action
     * @throws StationException if no test agent has that word; nothing is run for it
     */
    public static StationAction launching(String word) throws StationException {
        for (StationAction action : values()) {
            if (action.testAgent().filter(agent -> agent.equals(word)).isPresent()) {
                return action;
            }
        }
        throw new StationException(StationException.Kind.REFUSED, "Refused: \"" + word + "\" is not a test agent. The"
                + " test agents are failsafe, approval, information, junk and critical. Nothing was run.");
    }

    /**
     * Whether the action is asked about first, in a dialog that names what it acts on.
     *
     * @param state the state of the machine it acts on, or of the station's machine
     * @return whether to ask
     */
    public boolean confirmedOn(MachineState state) {
        return this == STOP || this == REMOVE || (this == INSTALL && state.softwareThere());
    }
}
