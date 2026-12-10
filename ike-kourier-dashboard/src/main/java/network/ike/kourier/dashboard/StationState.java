package network.ike.kourier.dashboard;

/**
 * What the dashboard knows of one station.
 */
public enum StationState {

    /** The station is there and not running. */
    STOPPED("Stopped"),
    /** The station is running. */
    RUNNING("Running"),
    /** The station was there when its machine last answered, and the software there no longer answers. */
    FAILED("Not answering");

    private final String words;

    StationState(String words) {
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
