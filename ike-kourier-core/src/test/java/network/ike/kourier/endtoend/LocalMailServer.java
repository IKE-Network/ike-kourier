package network.ike.kourier.endtoend;

import com.icegreen.greenmail.store.MailFolder;
import com.icegreen.greenmail.store.StoredMessage;
import com.icegreen.greenmail.user.GreenMailUser;
import com.icegreen.greenmail.util.GreenMail;
import com.icegreen.greenmail.util.ServerSetupTest;
import jakarta.mail.Address;
import jakarta.mail.Flags;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;

import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Properties;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * A real IMAP server inside the test, on a port the system chooses on 127.0.0.1, with one
 * invented account and the folders INBOX, Archive, Drafts and Sent. It runs IMAP only, so
 * nothing can be sent. The test's own checks read the server's store directly and never go
 * through IMAP, so what they see is what the server holds.
 */
final class LocalMailServer implements AutoCloseable {

    /** The invented account's sign-in name. */
    static final String USER = "owner@example.net";

    /** The account name both settings records give, written to each Mail store location. */
    static final String ACCOUNT = "example-imap";

    /**
     * One message as a folder holds it.
     *
     * @param uid               the message's UID in the folder
     * @param messageIdentifier the Message-ID header, or empty
     * @param inReplyTo         the In-Reply-To header, or empty
     * @param recipients        the addresses of the To header, in order
     * @param flags             the message's flags except Recent, sorted
     */
    record Held(long uid, String messageIdentifier, String inReplyTo, List<String> recipients, String flags) {
    }

    private final GreenMail greenMail;
    private final GreenMailUser user;
    private final String password = "invented-" + UUID.randomUUID();

    /** Starts the server and creates the account and its folders. */
    LocalMailServer() throws Exception {
        greenMail = new GreenMail(ServerSetupTest.IMAP.dynamicPort());
        greenMail.start();
        user = greenMail.setUser(USER, USER, password);
        for (String name : List.of("Archive", "Drafts", "Sent")) {
            greenMail.getManagers().getImapHostManager().createMailbox(user, name);
        }
    }

    /** Stops the server. */
    @Override
    public void close() {
        greenMail.stop();
    }

    /** The port the IMAP server listens on. */
    int port() {
        return greenMail.getImap().getPort();
    }

    /** Whether the server runs an SMTP server. It never does. */
    boolean hasSmtp() {
        return greenMail.getSmtp() != null || greenMail.getSmtps() != null;
    }

    /** The supplier of the account's invented password. */
    Supplier<String> password() {
        return () -> password;
    }

    /**
     * Puts a message into a folder exactly as given.
     *
     * @param folder   the folder's name
     * @param raw      the whole message
     * @param received the received time the store records
     * @return the message's UID
     */
    long deliver(String folder, byte[] raw, Instant received) throws Exception {
        MimeMessage message = new MimeMessage(Session.getInstance(new Properties()), new ByteArrayInputStream(raw));
        return folder(folder).appendMessage(message, new Flags(), Date.from(received));
    }

    /**
     * The messages a folder holds, in the store's order.
     *
     * @param folder the folder's name
     * @return what the store holds of each message
     */
    List<Held> held(String folder) throws MessagingException {
        List<Held> held = new ArrayList<>();
        for (StoredMessage stored : folder(folder).getMessages()) {
            MimeMessage message = stored.getMimeMessage();
            List<String> recipients = new ArrayList<>();
            Address[] to = message.getRecipients(Message.RecipientType.TO);
            if (to != null) {
                for (Address address : to) {
                    recipients.add(((InternetAddress) address).getAddress());
                }
            }
            held.add(new Held(stored.getUid(), header(message, "Message-ID"), header(message, "In-Reply-To"),
                    recipients, flags(stored.getFlags())));
        }
        return held;
    }

    private static String header(MimeMessage message, String name) throws MessagingException {
        String[] values = message.getHeader(name);
        return values == null ? "" : values[0];
    }

    private static String flags(Flags flags) {
        TreeSet<String> names = new TreeSet<>();
        for (Flags.Flag flag : flags.getSystemFlags()) {
            if (flag == Flags.Flag.ANSWERED) {
                names.add("\\Answered");
            } else if (flag == Flags.Flag.DELETED) {
                names.add("\\Deleted");
            } else if (flag == Flags.Flag.DRAFT) {
                names.add("\\Draft");
            } else if (flag == Flags.Flag.FLAGGED) {
                names.add("\\Flagged");
            } else if (flag == Flags.Flag.SEEN) {
                names.add("\\Seen");
            }
        }
        for (String keyword : flags.getUserFlags()) {
            names.add(keyword);
        }
        return String.join(" ", names);
    }

    private MailFolder folder(String name) {
        return greenMail.getManagers().getImapHostManager().getFolder(user, name);
    }
}
