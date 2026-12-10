package network.ike.kourier.dashboard;

import java.util.Optional;

/**
 * The states of a kourier that a station names, each with the words a person reads.
 */
public enum KourierState {

    /** Services are still passing the kourier between them. */
    IN_DIALOG("In dialog"),
    /** The kourier waits for the curator's answer. */
    WAITING_FOR_CURATOR("Waiting for the curator"),
    /** The kourier's question is settled. */
    SETTLED("Settled"),
    /** The kourier was closed without being settled. */
    CLOSED_UNSETTLED("Closed, not settled"),
    /** The kourier was set aside. */
    SET_ASIDE("Set aside");

    private final String words;

    KourierState(String words) {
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
     * The state a station's text names.
     *
     * @param text the state as the station wrote it, such as {@code WAITING_FOR_CURATOR}
     * @return the state, empty for a text this dashboard does not know
     */
    public static Optional<KourierState> of(String text) {
        for (KourierState state : values()) {
            if (state.name().equals(text)) {
                return Optional.of(state);
            }
        }
        return Optional.empty();
    }

    /**
     * A station's state text in words: the known state's words, and an unknown one as its own text.
     *
     * @param text the state as the station wrote it; may be null
     * @return the words, empty for null
     */
    public static String wordsFor(String text) {
        if (text == null) {
            return "";
        }
        return of(text).map(KourierState::words).orElse(text);
    }
}
