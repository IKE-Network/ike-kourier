package network.ike.kourier.dashboard;

/**
 * The commands of the station software that the dashboard runs, each by the word the software's
 * command takes. All but {@link #STATIONS} act on one named station, and are run as
 * {@code kourier --station <name> <word> [arguments]}.
 */
public enum StationCommand {

    /** The status of every station on the machine, as a JSON array. */
    STATIONS("stations", 0, false),
    /** Creates a station; its arguments are the roles its services play, one or more. */
    CREATE("create", StationCommand.ONE_OR_MORE, true),
    /** The station's card, as one JSON object. */
    CARD("card", 0, true),
    /** Gives the station the fleet's configuration, which it reads from standard input. */
    APPLY_FLEET("apply-fleet", 0, true),
    /** The station's state, as one JSON object. */
    STATUS("status", 0, true),
    /** The kouriers the station holds, as a JSON array. */
    KOURIERS("kouriers", 0, true),
    /** The chain of one kourier, as text. */
    SHOW("show", 1, true),
    /** Starts the station. */
    START("start", 0, true),
    /** Stops the station. */
    STOP("stop", 0, true),
    /** Puts one standard test agent into the station; its argument is the agent's word. */
    LAUNCH_TEST("launch-test", 1, true),
    /** Deletes a stopped station with its keys and kouriers. */
    REMOVE("remove", 0, true);

    /** The number {@link #arguments()} answers for a command that takes one argument or more. */
    public static final int ONE_OR_MORE = -1;

    private final String word;
    private final int arguments;
    private final boolean named;

    StationCommand(String word, int arguments, boolean named) {
        this.word = word;
        this.arguments = arguments;
        this.named = named;
    }

    /**
     * The word the software's command takes.
     *
     * @return the word
     */
    public String word() {
        return word;
    }

    /**
     * How many arguments follow the word.
     *
     * @return the number of arguments, or {@link #ONE_OR_MORE}
     */
    public int arguments() {
        return arguments;
    }

    /**
     * Whether the command acts on one named station.
     *
     * @return whether {@code --station <name>} goes before the word
     */
    public boolean named() {
        return named;
    }

    /**
     * Whether a number of arguments is one the command takes.
     *
     * @param count how many arguments follow the word
     * @return whether the command may be run with them
     */
    public boolean takes(int count) {
        return arguments == ONE_OR_MORE ? count >= 1 : count == arguments;
    }
}
