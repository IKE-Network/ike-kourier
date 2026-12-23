package network.ike.kourier.station.app;

import com.icegreen.greenmail.store.MailFolder;
import com.icegreen.greenmail.store.StoredMessage;
import com.icegreen.greenmail.user.GreenMailUser;
import com.icegreen.greenmail.util.GreenMail;
import com.icegreen.greenmail.util.ServerSetupTest;
import jakarta.mail.Flags;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Properties;
import java.util.TreeSet;
import java.util.UUID;

/**
 * A real IMAP server inside the test, on a port the system chooses on 127.0.0.1, with one
 * invented account and the folders INBOX and Sent. It runs IMAP only, so nothing can be sent. The
 * test's own checks read the server's store directly and never go through IMAP, so what they see
 * is what the server holds.
 */
final class LocalMailServer implements AutoCloseable {

    /** The invented account's sign-in name. */
    static final String USER = "owner@example.net";

    /** The account name the settings give, written to each Mail store location. */
    static final String ACCOUNT = "example-imap";

    private final GreenMail greenMail;
    private final GreenMailUser user;
    private final String password = "invented-" + UUID.randomUUID();

    /** Starts the server and creates the account and its folders. */
    LocalMailServer() throws Exception {
        greenMail = new GreenMail(ServerSetupTest.IMAP.dynamicPort());
        greenMail.start();
        user = greenMail.setUser(USER, USER, password);
        greenMail.getManagers().getImapHostManager().createMailbox(user, "Sent");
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

    /** The account's invented password. */
    String password() {
        return password;
    }

    /**
     * Puts a plain message into the INBOX.
     *
     * @param subject  the Subject, which also makes the Message-ID
     * @param sender   the From address
     * @param received the received time the store records
     */
    void deliver(String subject, String sender, Instant received) throws Exception {
        String raw = "Message-ID: <" + subject.replace(' ', '-') + "@example.org>\r\n"
                + "Date: Tue, 01 Dec 2026 10:00:00 +0000\r\n"
                + "From: " + sender + "\r\n"
                + "To: " + USER + "\r\n"
                + "Subject: " + subject + "\r\n"
                + "MIME-Version: 1.0\r\n"
                + "Content-Type: text/plain; charset=UTF-8\r\n"
                + "\r\n"
                + "The text of " + subject + ".\r\n";
        MimeMessage message = new MimeMessage(Session.getInstance(new Properties()),
                new ByteArrayInputStream(raw.getBytes(StandardCharsets.UTF_8)));
        inbox().appendMessage(message, new Flags(), Date.from(received));
    }

    /**
     * The flags of each message in the INBOX, in the store's order, without Recent.
     *
     * @return one entry for each message: the names of its flags, or the empty string
     */
    List<String> inboxFlags() {
        List<String> flags = new ArrayList<>();
        for (StoredMessage stored : inbox().getMessages()) {
            TreeSet<String> names = new TreeSet<>();
            for (Flags.Flag flag : stored.getFlags().getSystemFlags()) {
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
            names.addAll(List.of(stored.getFlags().getUserFlags()));
            flags.add(String.join(" ", names));
        }
        return flags;
    }

    private MailFolder inbox() {
        return greenMail.getManagers().getImapHostManager().getFolder(user, "INBOX");
    }
}
