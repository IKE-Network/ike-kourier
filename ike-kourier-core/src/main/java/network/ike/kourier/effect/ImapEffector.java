package network.ike.kourier.effect;

import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.Flags;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.search.AndTerm;
import jakarta.mail.search.FlagTerm;
import jakarta.mail.search.HeaderTerm;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.api.MailAdapter.MailLocation;
import org.eclipse.angus.mail.imap.AppendUID;
import org.eclipse.angus.mail.imap.IMAPFolder;
import org.eclipse.angus.mail.imap.IMAPStore;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Carries out a mail disposition in one IMAP account: it moves the message to a folder, sets a
 * flag on it, or saves an empty reply draft, as its {@link DispositionEffects} table says.
 *
 * <h2>What it never does</h2>
 *
 * <p>It never sends mail: it opens no SMTP connection and uses no transport. It never deletes a
 * message outright: it sets {@code \Deleted} and expunges only as the second half of a move,
 * only on the one message it has just copied, and only by UID. It closes every folder without
 * expunging. It creates no folder. It changes nothing unless its settings are enabled.
 *
 * <h2>Finding the message</h2>
 *
 * <p>The message is found by the folder, UIDVALIDITY and UID of its {@link MailLocation}. When
 * the location is in another account or another kind of store, the folder is gone, its
 * UIDVALIDITY has changed, or no message has the UID, every action is Action refused and
 * nothing is changed.
 *
 * <h2>A move</h2>
 *
 * <p>A move stays inside the account. When the server offers the IMAP MOVE extension, the
 * message is moved with it. Otherwise, when the server offers UIDPLUS, the message is copied
 * to the destination, flagged {@code \Deleted} in the source and removed with
 * {@code UID EXPUNGE} of that one UID, which leaves every other message of the folder alone,
 * whatever its flags. When the server offers neither, the move is Action refused: a plain
 * {@code EXPUNGE} would remove every message another client had flagged {@code \Deleted}.
 *
 * <h2>Outcomes</h2>
 *
 * <p>The actions of a disposition are taken in order. After one that does not complete, the
 * rest are not attempted and are recorded as Action refused. An error from the store is
 * Action failed with the store's message, never a thrown exception.
 *
 * <h2>Applying twice</h2>
 *
 * <p>A flag set twice is set once. A message that was moved is no longer at its location, so a
 * second move is refused and changes nothing. A reply draft is not saved when the drafts
 * folder already holds a draft whose In-Reply-To names the message.
 *
 * <h2>The password</h2>
 *
 * <p>The password comes from a supplier at each connection. It is passed to the store's
 * sign-in and kept nowhere, and it is never written to an Effect, a log or an exception
 * message.
 */
public final class ImapEffector implements MailEffector {

    private static final String NOT_ENABLED = "The effector is not enabled.";
    private static final String NOT_ATTEMPTED = "Not attempted, because an earlier action did not complete.";

    private final ImapSettings settings;
    private final Supplier<String> password;
    private final DispositionEffects table;
    private final String protocol;
    private final Session session;

    /**
     * Creates an effector. No connection is opened until a disposition is applied.
     *
     * @param settings how to reach the account, and whether the effector is enabled
     * @param password supplies the account's password at each connection; never kept
     * @param table    which actions each disposition causes
     */
    public ImapEffector(ImapSettings settings, Supplier<String> password, DispositionEffects table) {
        this.settings = Objects.requireNonNull(settings, "settings");
        this.password = Objects.requireNonNull(password, "password");
        this.table = Objects.requireNonNull(table, "table");
        this.protocol = settings.security() == ImapSettings.Security.IMPLICIT_TLS ? "imaps" : "imap";
        Properties properties = new Properties();
        properties.setProperty("mail.store.protocol", protocol);
        properties.setProperty("mail." + protocol + ".connectiontimeout", "30000");
        properties.setProperty("mail." + protocol + ".timeout", "60000");
        if (settings.security() == ImapSettings.Security.STARTTLS) {
            properties.setProperty("mail.imap.starttls.enable", "true");
            properties.setProperty("mail.imap.starttls.required", "true");
        }
        if (settings.security() != ImapSettings.Security.LOOPBACK_PLAINTEXT) {
            properties.setProperty("mail." + protocol + ".ssl.checkserveridentity", "true");
        }
        this.session = Session.getInstance(properties);
    }

    /**
     * Carries out a mail disposition and reports it as one effect: the first action that did
     * not complete, or the last action when all completed. A reply draft is made from the
     * header fields the store holds for the message. {@link #carryOut carryOut} reports every
     * action.
     *
     * @param chosenDisposition the Mail disposition concept the dialog settled on
     * @param location          where the store keeps the message
     * @return what was done
     */
    @Override
    public Effect apply(UUID chosenDisposition, MailLocation location) {
        List<Effect> effects = carryOut(chosenDisposition, location, Optional.empty());
        for (Effect effect : effects) {
            if (!ACTION_COMPLETED.equals(effect.outcome())) {
                return effect;
            }
        }
        return effects.getLast();
    }

    /**
     * Carries out a mail disposition, action by action, as the class description says.
     *
     * @param chosenDisposition the Mail disposition concept the dialog settled on
     * @param location          where the store keeps the message
     * @param replyHeaders      the header fields a reply draft is made from; when empty, the
     *                          From, Subject, Message-ID and References headers are read from
     *                          the store, and no body
     * @return one effect for each action the table gives the disposition, in order
     */
    @Override
    public List<Effect> carryOut(UUID chosenDisposition, MailLocation location,
                                 Optional<ReplyHeaders> replyHeaders) {
        List<MailAction> plan = table.actionsFor(chosenDisposition);
        if (!settings.enabled()) {
            return all(plan, ACTION_REFUSED, NOT_ENABLED);
        }
        boolean needsStore = false;
        for (MailAction action : plan) {
            needsStore |= action.changesStore();
        }
        if (!needsStore) {
            List<Effect> effects = new ArrayList<>();
            for (MailAction action : plan) {
                effects.add(withoutStore(action));
            }
            return effects;
        }
        if (!KourierTerm.IMAP_STORE.id().equals(location.storeKind())) {
            return all(plan, ACTION_REFUSED, "The message is not in an IMAP store.");
        }
        if (!settings.account().equals(location.account())) {
            return all(plan, ACTION_REFUSED, "The message is in the account " + location.account()
                    + ", and this effector acts on the account " + settings.account() + ".");
        }
        String secret;
        try {
            secret = password.get();
        } catch (RuntimeException e) {
            secret = null;
        }
        if (secret == null) {
            return all(plan, ACTION_FAILED, "The password could not be obtained.");
        }

        List<Effect> effects = new ArrayList<>();
        Store store = null;
        IMAPFolder source = null;
        try {
            store = session.getStore(protocol);
            store.connect(settings.host(), settings.port(), settings.user(), secret);
            Folder folder = store.getFolder(location.folder());
            if (!(folder instanceof IMAPFolder) || !folder.exists()) {
                return all(plan, ACTION_REFUSED, "The folder " + location.folder()
                        + " does not exist in the account.");
            }
            source = (IMAPFolder) folder;
            source.open(Folder.READ_WRITE);
            long validity = source.getUIDValidity();
            if (validity != location.folderValidity()) {
                return all(plan, ACTION_REFUSED, "The UIDVALIDITY of " + location.folder() + " is now "
                        + validity + ", not " + location.folderValidity()
                        + ", so the message number no longer names the message.");
            }
            Message message = source.getMessageByUID(location.messageNumber());
            if (message == null) {
                return all(plan, ACTION_REFUSED, "No message has UID " + location.messageNumber() + " in "
                        + location.folder() + ". It was moved or removed.");
            }
            boolean stopped = false;
            for (MailAction action : plan) {
                if (stopped) {
                    effects.add(new Effect(action.effectKind(), ACTION_REFUSED, "", NOT_ATTEMPTED));
                    continue;
                }
                Effect effect;
                try {
                    effect = perform(action, store, source, message, location, replyHeaders);
                } catch (MessagingException e) {
                    effect = new Effect(action.effectKind(), ACTION_FAILED, place(location),
                            describe(e, secret));
                }
                effects.add(effect);
                stopped = !ACTION_COMPLETED.equals(effect.outcome());
            }
            return effects;
        } catch (MessagingException e) {
            String reason = describe(e, secret);
            for (int i = effects.size(); i < plan.size(); i++) {
                effects.add(new Effect(plan.get(i).effectKind(), ACTION_FAILED, "", reason));
            }
            return effects;
        } finally {
            close(source);
            close(store);
        }
    }

    private Effect perform(MailAction action, Store store, IMAPFolder source, Message message,
                           MailLocation location, Optional<ReplyHeaders> replyHeaders)
            throws MessagingException {
        return switch (action) {
            case MailAction.MoveToFolder move -> move(move, store, source, message, location);
            case MailAction.SetFlag flag -> flag(flag, source, message, location);
            case MailAction.CreateReplyDraft draft -> draft(draft, store, source,
                    replyHeaders.isPresent() ? replyHeaders.get() : headersInStore(message));
            case MailAction.LeaveInPlace leave -> withoutStore(leave);
            case MailAction.Refuse refuse -> withoutStore(refuse);
        };
    }

    private static Effect withoutStore(MailAction action) {
        return switch (action) {
            case MailAction.LeaveInPlace leave ->
                    new Effect(leave.effectKind(), ACTION_COMPLETED, "", leave.message());
            case MailAction.Refuse refuse -> new Effect(refuse.effectKind(), ACTION_REFUSED, "", refuse.message());
            default -> throw new IllegalStateException("The action needs the store: " + action);
        };
    }

    private Effect move(MailAction.MoveToFolder action, Store store, IMAPFolder source, Message message,
                        MailLocation location) throws MessagingException {
        UUID kind = action.effectKind();
        if (action.folder().equals(source.getFullName())) {
            return new Effect(kind, ACTION_COMPLETED, place(location),
                    "The message is already in " + action.folder() + ".");
        }
        Folder target = store.getFolder(action.folder());
        if (!target.exists()) {
            return new Effect(kind, ACTION_REFUSED, "", "The folder " + action.folder()
                    + " does not exist in the account, and the effector creates no folder.");
        }
        boolean moveExtension = offers(source, "MOVE");
        boolean uidPlus = offers(source, "UIDPLUS");
        Message[] one = {message};
        if (moveExtension) {
            AppendUID[] moved = null;
            if (uidPlus) {
                moved = source.moveUIDMessages(one, target);
            } else {
                source.moveMessages(one, target);
            }
            return new Effect(kind, ACTION_COMPLETED, place(action.folder(), moved),
                    "Moved from " + location.folder() + " with the IMAP MOVE extension.");
        }
        if (uidPlus) {
            AppendUID[] copied = source.copyUIDMessages(one, target);
            try {
                message.setFlag(Flags.Flag.DELETED, true);
                source.expunge(one);
            } catch (MessagingException e) {
                try {
                    message.setFlag(Flags.Flag.DELETED, false);
                } catch (MessagingException alreadyReported) {
                    // The first error is the one recorded.
                }
                return new Effect(kind, ACTION_FAILED, place(action.folder(), copied),
                        "The message was copied to " + action.folder() + " and could not be removed from "
                                + location.folder() + ": " + describe(e, null));
            }
            return new Effect(kind, ACTION_COMPLETED, place(action.folder(), copied),
                    "Copied from " + location.folder() + ", then removed there by UID EXPUNGE of its UID alone.");
        }
        return new Effect(kind, ACTION_REFUSED, "", "The server offers neither MOVE nor UIDPLUS, so the"
                + " message cannot be removed from " + location.folder() + " without risk to other messages.");
    }

    private Effect flag(MailAction.SetFlag action, IMAPFolder source, Message message, MailLocation location)
            throws MessagingException {
        Flags flags = new Flags();
        if (action.keyword()) {
            Flags permanent = source.getPermanentFlags();
            if (permanent == null
                    || !(permanent.contains(Flags.Flag.USER) || permanent.contains(action.flag()))) {
                return new Effect(action.effectKind(), ACTION_REFUSED, "", "The folder " + location.folder()
                        + " does not keep the keyword " + action.flag() + ".");
            }
            flags.add(action.flag());
        } else {
            flags.add(switch (action.flag().toLowerCase(Locale.ROOT)) {
                case "\\flagged" -> Flags.Flag.FLAGGED;
                case "\\seen" -> Flags.Flag.SEEN;
                default -> Flags.Flag.ANSWERED;
            });
        }
        message.setFlags(flags, true);
        return new Effect(action.effectKind(), ACTION_COMPLETED, place(location) + " " + action.flag(),
                "The flag is set.");
    }

    private Effect draft(MailAction.CreateReplyDraft action, Store store, IMAPFolder source,
                         ReplyHeaders headers) throws MessagingException {
        UUID kind = action.effectKind();
        Folder folder = store.getFolder(action.draftsFolder());
        if (!(folder instanceof IMAPFolder) || !folder.exists()) {
            return new Effect(kind, ACTION_REFUSED, "", "The folder " + action.draftsFolder()
                    + " does not exist in the account, and the effector creates no folder.");
        }
        IMAPFolder drafts = (IMAPFolder) folder;
        InternetAddress[] recipients;
        try {
            recipients = InternetAddress.parse(headers.sender(), false);
        } catch (AddressException e) {
            recipients = new InternetAddress[0];
        }
        if (recipients.length == 0) {
            return new Effect(kind, ACTION_REFUSED, "", "The message has no sender a reply can be addressed to.");
        }
        boolean identified = !headers.messageIdentifier().isEmpty()
                && !headers.messageIdentifier().startsWith("digest:");
        String original = "<" + headers.messageIdentifier() + ">";
        if (identified) {
            drafts.open(Folder.READ_ONLY);
            try {
                Message[] found = drafts.search(new AndTerm(new HeaderTerm("In-Reply-To", original),
                        new FlagTerm(new Flags(Flags.Flag.DRAFT), true)));
                if (found.length > 0) {
                    return new Effect(kind, ACTION_COMPLETED,
                            place(action.draftsFolder(), drafts.getUIDValidity(), drafts.getUID(found[0])),
                            "A draft reply to the message was already there, and none was added.");
                }
            } finally {
                drafts.close(false);
            }
        }
        MimeMessage draft = new DraftMessage(session);
        draft.setRecipients(Message.RecipientType.TO, recipients);
        String subject = headers.subjectLine();
        draft.setSubject(subject.regionMatches(true, 0, "Re:", 0, 3) ? subject : "Re: " + subject, "UTF-8");
        if (identified) {
            draft.setHeader("In-Reply-To", original);
            draft.setHeader("References", headers.threadReferences().isBlank() ? original
                    : headers.threadReferences().strip() + " " + original);
        }
        draft.setText("", "UTF-8");
        draft.setFlag(Flags.Flag.DRAFT, true);
        draft.saveChanges();
        Message[] one = {draft};
        AppendUID[] appended = null;
        if (offers(source, "UIDPLUS")) {
            appended = drafts.appendUIDMessages(one);
        } else {
            drafts.appendMessages(one);
        }
        return new Effect(kind, ACTION_COMPLETED, place(action.draftsFolder(), appended),
                "An empty reply draft was saved. Nothing was sent.");
    }

    /** The header fields of a message as the store holds them. The body is not fetched. */
    private static ReplyHeaders headersInStore(Message message) throws MessagingException {
        String identifier = header(message, "Message-ID").strip();
        if (identifier.startsWith("<") && identifier.endsWith(">")) {
            identifier = identifier.substring(1, identifier.length() - 1);
        }
        String subject = message.getSubject();
        return new ReplyHeaders(identifier, subject == null ? "" : subject, header(message, "From"),
                header(message, "References"));
    }

    private static String header(Message message, String name) throws MessagingException {
        String[] values = message.getHeader(name);
        return values == null || values.length == 0 ? "" : values[0];
    }

    private boolean offers(IMAPFolder folder, String capability) throws MessagingException {
        return !settings.ignoredCapabilities().contains(capability)
                && folder.getStore() instanceof IMAPStore store && store.hasCapability(capability);
    }

    private static List<Effect> all(List<MailAction> plan, UUID outcome, String message) {
        List<Effect> effects = new ArrayList<>();
        for (MailAction action : plan) {
            effects.add(new Effect(action.effectKind(), outcome, "", message));
        }
        return effects;
    }

    private static String place(MailLocation location) {
        return place(location.folder(), location.folderValidity(), location.messageNumber());
    }

    private static String place(String folder, long validity, long uid) {
        return folder + " UIDVALIDITY " + validity + " UID " + uid;
    }

    private static String place(String folder, AppendUID[] placed) {
        if (placed == null || placed.length == 0 || placed[0] == null) {
            return folder;
        }
        return place(folder, placed[0].uidvalidity, placed[0].uid);
    }

    /** An error in words, without the server's text for a refused sign-in and without the password. */
    private static String describe(MessagingException e, String secret) {
        if (e instanceof AuthenticationFailedException) {
            return "The mail store refused the sign-in.";
        }
        String text = e.getMessage() == null || e.getMessage().isBlank() ? e.getClass().getSimpleName()
                : e.getMessage();
        if (secret != null && !secret.isEmpty()) {
            text = text.replace(secret, "[withheld]");
        }
        return "The mail store reported: " + text;
    }

    private static void close(IMAPFolder folder) {
        if (folder != null && folder.isOpen()) {
            try {
                folder.close(false);
            } catch (MessagingException | RuntimeException e) {
                // Nothing is pending on a folder closed without expunging.
            }
        }
    }

    private static void close(Store store) {
        if (store != null) {
            try {
                store.close();
            } catch (MessagingException | RuntimeException e) {
                // The connection is given up either way.
            }
        }
    }

    /**
     * A draft that is given no Message-ID: the owner's mail program assigns one when the reply
     * is sent, and one made here would carry this machine's user and host names.
     */
    private static final class DraftMessage extends MimeMessage {

        private DraftMessage(Session session) {
            super(session);
        }

        @Override
        protected void updateMessageID() {
            // No Message-ID is written.
        }
    }
}
