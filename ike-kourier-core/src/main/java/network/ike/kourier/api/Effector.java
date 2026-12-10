package network.ike.kourier.api;

import java.util.UUID;

/**
 * Carries out a disposition in the outside world. Workstream: effectors.
 *
 * <p>An effector acts only on a Kourier disposition whose thread outcome is Thread settled. It
 * records every action as an Effect record in its own commit, so that no later step undoes an
 * outside change without a person's confirmation. Applying the same disposition twice has the
 * effect of applying it once.
 */
public interface Effector {

    /**
     * What an effector did.
     *
     * @param effectKind the Effect kind concept
     * @param outcome    the Action outcome concept: Action completed, Action refused or Action
     *                   failed
     * @param reference  what was touched, in the outside system's terms
     * @param message    a message about the outcome, or empty
     */
    record Effect(UUID effectKind, UUID outcome, String reference, String message) {
    }

    /**
     * Carries out a mail disposition.
     *
     * @param chosenDisposition the Mail disposition concept the dialog settled on
     * @param location          where the store keeps the message
     * @return what was done
     */
    Effect apply(UUID chosenDisposition, MailAdapter.MailLocation location);
}
