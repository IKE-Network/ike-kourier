package network.ike.kourier.effect;

import network.ike.kourier.KourierTerm;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The table from each Mail disposition concept to the actions an effector takes for it. It is
 * configuration: an effector is given one and does nothing the table does not say.
 *
 * <p>{@link #conservativeDefault()} is a proposal for the owner to settle, not a decision. It
 * is conservative on purpose: nothing in it leaves the account, nothing is deleted, and the
 * two dispositions that could only be carried out by sending mail are refused.
 */
public final class DispositionEffects {

    /** The folder the default table archives to. */
    public static final String DEFAULT_ARCHIVE_FOLDER = "Archive";

    /** The folder the default table moves junk to. */
    public static final String DEFAULT_JUNK_FOLDER = "Junk";

    /** The folder the default table saves reply drafts in. */
    public static final String DEFAULT_DRAFTS_FOLDER = "Drafts";

    /** The keyword the default table sets on a deferred message. */
    public static final String DEFAULT_DEFERRED_KEYWORD = "Deferred";

    private final Map<UUID, List<MailAction>> plans;

    private DispositionEffects(Map<UUID, List<MailAction>> plans) {
        this.plans = plans;
    }

    /**
     * The proposed default, for the owner to settle.
     *
     * <ul>
     * <li>Archive mail: move to the folder {@code Archive}.</li>
     * <li>Mark as junk: move to the folder {@code Junk}. The sender is not reported and
     * nothing is deleted.</li>
     * <li>Reply needed: set {@code \Flagged}, then save an empty reply draft in
     * {@code Drafts}.</li>
     * <li>Defer mail: set the keyword {@code Deferred}. Nothing shows the message again
     * later; that needs a design.</li>
     * <li>Keep in inbox: no change, recorded as Action completed.</li>
     * <li>Delegate mail: refused, because handing a message to someone else means sending
     * mail.</li>
     * <li>Unsubscribe from list: refused, because unsubscribing means sending mail or
     * visiting an address the message supplies.</li>
     * </ul>
     *
     * @return the default table
     */
    public static DispositionEffects conservativeDefault() {
        Map<UUID, List<MailAction>> plans = new LinkedHashMap<>();
        plans.put(KourierTerm.ARCHIVE_MAIL.id(),
                List.of(new MailAction.MoveToFolder(DEFAULT_ARCHIVE_FOLDER)));
        plans.put(KourierTerm.MARK_AS_JUNK.id(),
                List.of(new MailAction.MoveToFolder(DEFAULT_JUNK_FOLDER)));
        plans.put(KourierTerm.REPLY_NEEDED.id(),
                List.of(new MailAction.SetFlag("\\Flagged"),
                        new MailAction.CreateReplyDraft(DEFAULT_DRAFTS_FOLDER)));
        plans.put(KourierTerm.DEFER_MAIL.id(),
                List.of(new MailAction.SetFlag(DEFAULT_DEFERRED_KEYWORD)));
        plans.put(KourierTerm.KEEP_IN_INBOX.id(),
                List.of(new MailAction.LeaveInPlace("Keep in inbox changes nothing in the store.")));
        plans.put(KourierTerm.DELEGATE_MAIL.id(),
                List.of(new MailAction.Refuse(
                        "Delegate mail would require sending mail, which no v0 effector does.")));
        plans.put(KourierTerm.UNSUBSCRIBE_FROM_LIST.id(),
                List.of(new MailAction.Refuse(
                        "Unsubscribe from list would require sending mail or visiting an address the"
                                + " message supplies, which no v0 effector does.")));
        return new DispositionEffects(plans);
    }

    /**
     * This table with the actions of one disposition replaced.
     *
     * @param disposition one of the seven Mail disposition concepts
     * @param actions     the actions, in the order they are taken; a move, if there is one,
     *                    is last, because the message is found by its place in the source folder
     * @return the changed table
     * @throws IllegalArgumentException if the concept is not a Mail disposition, there is no
     *                                  action, or an action follows a move
     */
    public DispositionEffects with(KourierTerm disposition, List<MailAction> actions) {
        if (!KourierTerm.MAIL_DISPOSITION.termName().equals(disposition.parentName())) {
            throw new IllegalArgumentException(disposition.termName() + " is not a Mail disposition.");
        }
        if (actions.isEmpty()) {
            throw new IllegalArgumentException("A disposition has at least one action, if only a refusal.");
        }
        for (int i = 0; i < actions.size() - 1; i++) {
            if (actions.get(i) instanceof MailAction.MoveToFolder) {
                throw new IllegalArgumentException("A move is the last action of a disposition.");
            }
        }
        Map<UUID, List<MailAction>> changed = new LinkedHashMap<>(plans);
        changed.put(disposition.id(), List.copyOf(actions));
        return new DispositionEffects(changed);
    }

    /**
     * The actions for a disposition, in order.
     *
     * @param disposition the Chosen disposition of a Kourier disposition
     * @return the actions, never empty; a single refusal when the table has no entry for the
     *         concept
     */
    public List<MailAction> actionsFor(UUID disposition) {
        List<MailAction> actions = plans.get(disposition);
        if (actions == null) {
            return List.of(new MailAction.Refuse("No effect is configured for this disposition."));
        }
        return actions;
    }

    /**
     * The whole table.
     *
     * @return the actions of each disposition, by Mail disposition concept UUID
     */
    public Map<UUID, List<MailAction>> plans() {
        return Map.copyOf(plans);
    }
}
