package network.ike.kourier.runner;

import java.time.Instant;

/**
 * Something that brings new kouriers to the node at the start of a pass, such as a mail scan.
 * A launcher hands its commits to the node itself, as
 * {@link network.ike.kourier.mail.imap.MailLaunchStation#scan} does.
 */
@FunctionalInterface
public interface Launcher {

    /**
     * Runs the launcher once.
     *
     * @param now the time of the pass
     * @throws Exception if the launcher fails. The runner reports it and goes on with the pass.
     */
    void launch(Instant now) throws Exception;
}
