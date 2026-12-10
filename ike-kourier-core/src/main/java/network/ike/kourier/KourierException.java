package network.ike.kourier;

/**
 * A kourier that the contract refuses: a broken chain, a bad signature, a malformed record.
 */
public class KourierException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message what was refused and why
     */
    public KourierException(String message) {
        super(message);
    }

    /**
     * Creates the exception with its cause.
     *
     * @param message what was refused and why
     * @param cause   the underlying failure
     */
    public KourierException(String message, Throwable cause) {
        super(message, cause);
    }
}
