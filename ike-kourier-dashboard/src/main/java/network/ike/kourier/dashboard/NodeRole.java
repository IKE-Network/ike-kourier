package network.ike.kourier.dashboard;

/**
 * The roles a node's stations can play, each by the word the node's {@code create} command takes.
 */
public enum NodeRole {

    /** Takes mail in and turns each message into a kourier. */
    MAIL_ADAPTER("mail-adapter", "Mail adapter"),
    /** Scores a kourier's message. */
    SCORING("scoring", "Scoring"),
    /** Decides where a kourier goes next. */
    KERNEL("kernel", "Kernel"),
    /** Puts a kourier before the person who answers it. */
    CURATOR("curator", "Curator");

    private final String word;
    private final String label;

    NodeRole(String word, String label) {
        this.word = word;
        this.label = label;
    }

    /**
     * The word the node's command takes.
     *
     * @return the word, such as {@code mail-adapter}
     */
    public String word() {
        return word;
    }

    /**
     * The role as a person reads it.
     *
     * @return the label, such as "Mail adapter"
     */
    public String label() {
        return label;
    }

    /**
     * The role a word names.
     *
     * @param word the word as the node's command takes it
     * @return the role
     * @throws NodeException if no role has that word; nothing is run for it
     */
    public static NodeRole of(String word) throws NodeException {
        for (NodeRole role : values()) {
            if (role.word.equals(word)) {
                return role;
            }
        }
        throw new NodeException(NodeException.Kind.REFUSED, "Refused: \"" + word + "\" is not a role a node's"
                + " stations can play. The roles are mail-adapter, scoring, kernel and curator. Nothing was run.");
    }
}
