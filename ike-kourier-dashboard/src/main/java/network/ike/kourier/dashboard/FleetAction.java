package network.ike.kourier.dashboard;

/**
 * What a person can do to the fleet as a whole.
 */
public enum FleetAction {

    /** Creates two stations on this Mac that between them play every role, and starts them. */
    CREATE_TEST_FLEET("Create the test fleet", "Creating the test fleet"),
    /** Creates a station on a machine, adds it to the fleet and starts it. */
    ADD_STATION("Add a station…", "Adding a station"),
    /** Gives every station of the fleet the fleet's configuration. */
    APPLY("Apply the configuration", "Applying the configuration"),
    /**
     * Reinstalls the station software on every machine that has it, one machine at a time, and
     * restarts each station that was running there.
     */
    UPDATE_FLEET("Update every station…", "Updating every station");

    private final String label;
    private final String under;

    FleetAction(String label, String under) {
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
     * What the window says while the action is under way.
     *
     * @return the words, such as "Applying the configuration"
     */
    public String underWay() {
        return under;
    }
}
