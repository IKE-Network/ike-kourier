package network.ike.kourier.dashboard;

/**
 * What the dashboard knows of one machine and the station software on it.
 */
public enum MachineState {

    /** Not read yet. */
    CHECKING("Checking"),
    /** The machine does not answer. */
    UNREACHABLE("Unreachable"),
    /** The machine answers and has no station software. */
    NOT_INSTALLED("Not installed"),
    /** The station software is installed and listed the machine's stations. */
    INSTALLED("Installed"),
    /** The station software is installed and its stations could not be read. */
    FAILED("Not answering");

    private final String words;

    MachineState(String words) {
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
     * Whether the station software is on the machine, as far as is known: it answered, or it is there
     * and failed to.
     *
     * @return whether an install would be a reinstall
     */
    public boolean softwareThere() {
        return this == INSTALLED || this == FAILED;
    }
}
