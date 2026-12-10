package network.ike.kourier.station.language;

/**
 * A model gave no usable answer: the request failed, the model declined, or the answer was not
 * one of the allowed dispositions with a reason. The message never holds a credential.
 */
public final class LanguageModelException extends Exception {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message what went wrong, in words a person can read, with no credential in it
     */
    public LanguageModelException(String message) {
        super(message);
    }
}
