package network.ike.kourier.effect;

import network.ike.kourier.KourierTerm;

import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * One thing an effector does, or declines to do, because of a mail disposition. The v0 actions
 * that change a store are a move to a folder, a flag and an empty reply draft. No action sends
 * mail and none deletes a message.
 */
public sealed interface MailAction {

    /**
     * The Effect kind concept an Effect record of this action is written with.
     *
     * @return the concept's UUID
     */
    UUID effectKind();

    /**
     * Whether the action needs the mail store.
     *
     * @return true for a move, a flag and a draft; false for an action that changes nothing
     */
    default boolean changesStore() {
        return true;
    }

    /**
     * Moves the message to another folder of the same account. The folder must exist: an
     * effector creates no folder.
     *
     * @param folder the destination folder's name in the store
     */
    record MoveToFolder(String folder) implements MailAction {

        /**
         * Checks the folder name.
         *
         * @throws IllegalArgumentException if the name is blank
         */
        public MoveToFolder {
            requireText(folder, "A destination folder has a name.");
        }

        /**
         * The Move to mail folder concept.
         *
         * @return the concept's UUID
         */
        @Override
        public UUID effectKind() {
            return KourierTerm.MOVE_TO_MAIL_FOLDER.id();
        }
    }

    /**
     * Sets a flag on the message where it is. The flag is {@code \Flagged}, {@code \Seen} or
     * {@code \Answered}, or a keyword such as {@code Deferred}. {@code \Deleted} is never
     * accepted, because setting it is the first half of deleting a message.
     *
     * @param flag the system flag with its backslash, or a keyword
     */
    record SetFlag(String flag) implements MailAction {

        private static final Set<String> SYSTEM_FLAGS = Set.of("\\flagged", "\\seen", "\\answered");

        /**
         * Checks the flag.
         *
         * @throws IllegalArgumentException if the flag is blank, is a system flag other than
         *                                  the three accepted, or is not an IMAP atom
         */
        public SetFlag {
            requireText(flag, "A flag has a name.");
            if (flag.startsWith("\\")) {
                if (!SYSTEM_FLAGS.contains(flag.toLowerCase(Locale.ROOT))) {
                    throw new IllegalArgumentException(
                            "The system flags an effector sets are \\Flagged, \\Seen and \\Answered, not " + flag);
                }
            } else {
                for (int i = 0; i < flag.length(); i++) {
                    char c = flag.charAt(i);
                    if (c <= ' ' || c >= 127 || "(){%*\"\\]".indexOf(c) >= 0) {
                        throw new IllegalArgumentException("A keyword flag is an IMAP atom: " + flag);
                    }
                }
            }
        }

        /**
         * Whether the flag is a keyword and not a system flag.
         *
         * @return true for a keyword
         */
        public boolean keyword() {
            return !flag.startsWith("\\");
        }

        /**
         * The Set mail flag concept.
         *
         * @return the concept's UUID
         */
        @Override
        public UUID effectKind() {
            return KourierTerm.SET_MAIL_FLAG.id();
        }
    }

    /**
     * Saves an empty reply to the message in a drafts folder, with the Draft flag. The reply is
     * addressed to the original sender, its subject is the original's after "Re: ", and its
     * In-Reply-To and References name the original. It has no body text. Nothing is sent.
     *
     * @param draftsFolder the drafts folder's name in the store, which must exist
     */
    record CreateReplyDraft(String draftsFolder) implements MailAction {

        /**
         * Checks the folder name.
         *
         * @throws IllegalArgumentException if the name is blank
         */
        public CreateReplyDraft {
            requireText(draftsFolder, "A drafts folder has a name.");
        }

        /**
         * The Create reply draft concept.
         *
         * @return the concept's UUID
         */
        @Override
        public UUID effectKind() {
            return KourierTerm.CREATE_REPLY_DRAFT.id();
        }
    }

    /**
     * Changes nothing, and is recorded as Action completed with a message that says so.
     *
     * @param message the outcome message of the Effect record
     */
    record LeaveInPlace(String message) implements MailAction {

        /**
         * Checks the message.
         *
         * @throws IllegalArgumentException if the message is blank
         */
        public LeaveInPlace {
            requireText(message, "An action that changes nothing says so in its message.");
        }

        /**
         * The Effect kind concept itself, because no outside change of any kind is made. Which
         * concept an Effect record of no change is written with is the owner's to settle.
         *
         * @return the concept's UUID
         */
        @Override
        public UUID effectKind() {
            return KourierTerm.EFFECT_KIND.id();
        }

        /**
         * This action does not need the store.
         *
         * @return false
         */
        @Override
        public boolean changesStore() {
            return false;
        }
    }

    /**
     * Declines to act, and is recorded as Action refused with the reason.
     *
     * @param message the reason, the outcome message of the Effect record
     */
    record Refuse(String message) implements MailAction {

        /**
         * Checks the message.
         *
         * @throws IllegalArgumentException if the message is blank
         */
        public Refuse {
            requireText(message, "A refusal gives its reason.");
        }

        /**
         * The Effect kind concept itself, because no v0 effect kind carries the disposition
         * out. Which concept such a refusal is written with is the owner's to settle.
         *
         * @return the concept's UUID
         */
        @Override
        public UUID effectKind() {
            return KourierTerm.EFFECT_KIND.id();
        }

        /**
         * This action does not need the store.
         *
         * @return false
         */
        @Override
        public boolean changesStore() {
            return false;
        }
    }

    private static void requireText(String text, String rule) {
        Objects.requireNonNull(text, rule);
        if (text.isBlank()) {
            throw new IllegalArgumentException(rule);
        }
    }
}
