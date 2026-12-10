package network.ike.kourier.dashboard;

import java.util.Objects;

/**
 * A node could not be asked, or answered with a failure. Its message is written for a person.
 */
public final class NodeException extends Exception {

    private static final long serialVersionUID = 1L;

    /** Why asking a node failed. */
    public enum Kind {
        /** The machine did not answer over ssh. */
        UNREACHABLE,
        /** The machine answered, and has no node command. */
        NOT_INSTALLED,
        /** The command was refused before anything ran, such as for an argument it may not carry. */
        REFUSED,
        /** The command ran past its time limit and was stopped. */
        TIMED_OUT,
        /** The command ended with a failure. */
        FAILED,
        /** The command succeeded, and what it printed could not be read. */
        UNREADABLE
    }

    /** Why asking the node failed. */
    private final Kind kind;

    /**
     * Creates the failure.
     *
     * @param kind    why it failed
     * @param message the failure in plain words
     */
    public NodeException(Kind kind, String message) {
        super(message);
        this.kind = Objects.requireNonNull(kind, "kind");
    }

    /**
     * Why asking the node failed.
     *
     * @return the kind of failure
     */
    public Kind kind() {
        return kind;
    }
}
