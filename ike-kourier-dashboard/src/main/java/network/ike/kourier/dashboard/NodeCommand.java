package network.ike.kourier.dashboard;

/**
 * The commands of the node software that the dashboard runs, each by the word the software's
 * command takes. All but {@link #NODES} act on one named node, and are run as
 * {@code kourier --node <name> <word> [arguments]}.
 */
public enum NodeCommand {

    /** The status of every node on the machine, as a JSON array. */
    NODES("nodes", 0, false),
    /** Creates a node; its arguments are the roles its stations play, one or more. */
    CREATE("create", NodeCommand.ONE_OR_MORE, true),
    /** The node's card, as one JSON object. */
    CARD("card", 0, true),
    /** Gives the node the fleet's configuration, which it reads from standard input. */
    APPLY_FLEET("apply-fleet", 0, true),
    /** The node's state, as one JSON object. */
    STATUS("status", 0, true),
    /** The kouriers the node holds, as a JSON array. */
    KOURIERS("kouriers", 0, true),
    /** The chain of one kourier, as text. */
    SHOW("show", 1, true),
    /** Starts the node. */
    START("start", 0, true),
    /** Stops the node. */
    STOP("stop", 0, true),
    /** Puts one standard test agent into the node; its argument is the agent's word. */
    LAUNCH_TEST("launch-test", 1, true),
    /** Deletes a stopped node with its keys and kouriers. */
    REMOVE("remove", 0, true);

    /** The number {@link #arguments()} answers for a command that takes one argument or more. */
    public static final int ONE_OR_MORE = -1;

    private final String word;
    private final int arguments;
    private final boolean named;

    NodeCommand(String word, int arguments, boolean named) {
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
     * Whether the command acts on one named node.
     *
     * @return whether {@code --node <name>} goes before the word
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
