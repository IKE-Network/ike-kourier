package network.ike.kourier.effect;

import network.ike.kourier.Ids;
import network.ike.kourier.api.Effector;
import network.ike.kourier.api.MailAdapter.MailLocation;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * An effector that reports each action of a disposition separately, so that a station writes
 * one Effect record for each. A disposition such as Reply needed has two actions, and
 * {@link Effector#apply} has room to report one.
 */
public interface MailEffector extends Effector {

    /** The Action completed concept of the starter set. */
    UUID ACTION_COMPLETED = Ids.foundation("Action completed");

    /** The Action refused concept of the starter set. */
    UUID ACTION_REFUSED = Ids.foundation("Action refused");

    /** The Action failed concept of the starter set. */
    UUID ACTION_FAILED = Ids.foundation("Action failed");

    /**
     * Carries out a mail disposition, action by action.
     *
     * @param chosenDisposition the Mail disposition concept the dialog settled on
     * @param location          where the store keeps the message
     * @param replyHeaders      the header fields a reply draft is made from; when empty, an
     *                          effector that needs them reads them from the store
     * @return one effect for each action of the disposition, in order, never empty
     */
    List<Effect> carryOut(UUID chosenDisposition, MailLocation location, Optional<ReplyHeaders> replyHeaders);
}
