package network.ike.kourier.dashboard;

/**
 * The roles a station's services can play, each by the word the station's {@code create} command takes.
 */
public enum ServiceKind {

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

    ServiceKind(String word, String label) {
        this.word = word;
        this.label = label;
    }

    /**
     * The word the station's command takes.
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
     * @param word the word as the station's command takes it
     * @return the role
     * @throws StationException if no role has that word; nothing is run for it
     */
    public static ServiceKind of(String word) throws StationException {
        for (ServiceKind role : values()) {
            if (role.word.equals(word)) {
                return role;
            }
        }
        throw new StationException(StationException.Kind.REFUSED, "Refused: \"" + word + "\" is not a role a station's"
                + " services can play. The roles are mail-adapter, scoring, kernel and curator. Nothing was run.");
    }
}
