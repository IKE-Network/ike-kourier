package network.ike.kourier.curator.view;

/** A station's command could not be run, or refused what it was asked; the message says why. */
public final class CuratorException extends Exception {

    /**
     * Creates the exception.
     *
     * @param message what went wrong, in words a person reads
     */
    public CuratorException(String message) {
        super(message);
    }
}
