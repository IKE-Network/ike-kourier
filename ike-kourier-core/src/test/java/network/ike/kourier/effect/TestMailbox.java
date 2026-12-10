package network.ike.kourier.effect;

import com.icegreen.greenmail.user.GreenMailUser;
import com.icegreen.greenmail.util.GreenMail;
import com.icegreen.greenmail.util.ServerSetup;
import jakarta.mail.Flags;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.UIDFolder;
import jakarta.mail.internet.MimeMessage;
import network.ike.kourier.Ids;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.api.MailAdapter.MailFact;
import network.ike.kourier.api.MailAdapter.MailLocation;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * An IMAP server inside the test, on a port the system picks, with one invented account and the
 * folders INBOX, Archive, Junk and Drafts. It runs no SMTP server, so nothing can be sent.
 * Messages are placed in INBOX directly. Every address is invented, at example.org or
 * example.net.
 */
final class TestMailbox implements AutoCloseable {

    /** The account name the Mail store locations of the tests carry. */
    static final String ACCOUNT = "example-imap";

    private static final String USER = "owner";
    private static final Instant RECEIVED = Instant.parse("2026-12-08T10:00:00Z");

    /**
     * One message as a folder holds it.
     *
     * @param uid               the message's UID
     * @param messageIdentifier the Message-ID header, or empty
     * @param flags             the message's flags except Recent, sorted
     */
    record Held(long uid, String messageIdentifier, String flags) {
    }

    private final GreenMail server;
    private final GreenMailUser user;
    private final String secret = "invented-" + UUID.randomUUID();
    private final int port;

    /** Starts the server and creates the account and its folders. */
    TestMailbox() {
        server = new GreenMail(new ServerSetup[] {ServerSetup.IMAP.dynamicPort()});
        server.start();
        port = server.getImap().getPort();
        user = server.setUser("owner@example.net", USER, secret);
        try (Client client = new Client()) {
            for (String name : List.of("Archive", "Junk", "Drafts")) {
                client.store.getFolder(name).create(Folder.HOLDS_MESSAGES);
            }
        } catch (MessagingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Settings for the test account, enabled. */
    ImapSettings settings() {
        return new ImapSettings(ACCOUNT, "127.0.0.1", port, ImapSettings.Security.LOOPBACK_PLAINTEXT, USER)
                .withEnabled(true);
    }

    /** The supplier of the test account's invented password. */
    Supplier<String> password() {
        return () -> secret;
    }

    /** The invented password, for a test that checks it appears in no outcome message. */
    String secret() {
        return secret;
    }

    /** Whether the test server runs an SMTP server. It never does. */
    boolean hasSmtp() {
        return server.getSmtp() != null || server.getSmtps() != null;
    }

    /** Stops the server. A later connection to its port is refused. */
    @Override
    public void close() {
        server.stop();
    }

    /**
     * Places an invented message in INBOX and reports it as a mail adapter would.
     *
     * @param messageIdentifier the Message-ID without angle brackets
     * @param sender            the From header
     * @param subject           the Subject header
     * @param references        the References header, or empty
     * @return the message with its location in the test server
     */
    MailFact deliver(String messageIdentifier, String sender, String subject, String references) {
        List<String> lines = new ArrayList<>();
        lines.add("Message-ID: <" + messageIdentifier + ">");
        lines.add("Date: Tue, 08 Dec 2026 09:59:56 +0000");
        lines.add("From: " + sender);
        lines.add("To: Owner Example <owner@example.net>");
        lines.add("Subject: " + subject);
        if (!references.isEmpty()) {
            lines.add("References: " + references);
        }
        lines.add("MIME-Version: 1.0");
        lines.add("Content-Type: text/plain; charset=utf-8");
        lines.add("");
        lines.add("An invented message body that no effector reads.");
        lines.add("");
        byte[] content = String.join("\r\n", lines).getBytes(StandardCharsets.UTF_8);
        try {
            user.deliver(new MimeMessage(Session.getInstance(new Properties()), new ByteArrayInputStream(content)));
        } catch (MessagingException e) {
            throw new IllegalStateException(e);
        }
        long uid = 0;
        for (Held held : held("INBOX")) {
            if (held.messageIdentifier().equals("<" + messageIdentifier + ">")) {
                uid = held.uid();
            }
        }
        return new MailFact(messageIdentifier, subject, sender, "Owner Example <owner@example.net>", "",
                RECEIVED.minusSeconds(4), RECEIVED, "", "", "", references, "", content.length,
                Ids.digest("SHA-256").digest(content), content,
                new MailLocation(ACCOUNT, KourierTerm.IMAP_STORE.id(), "INBOX", validity("INBOX"), uid, ""),
                false, "");
    }

    /** Places an invented message from Dana in INBOX. */
    MailFact deliver(String messageIdentifier) {
        return deliver(messageIdentifier, "Dana Example <dana@example.org>", "Draft agenda for Thursday", "");
    }

    /** The UIDVALIDITY of a folder. */
    long validity(String folder) {
        try (Client client = new Client()) {
            return ((UIDFolder) client.store.getFolder(folder)).getUIDValidity();
        } catch (MessagingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The messages a folder holds, in UID order. */
    List<Held> held(String folder) {
        try (Client client = new Client()) {
            Folder opened = client.store.getFolder(folder);
            opened.open(Folder.READ_ONLY);
            List<Held> held = new ArrayList<>();
            for (Message message : opened.getMessages()) {
                String[] identifier = message.getHeader("Message-ID");
                held.add(new Held(((UIDFolder) opened).getUID(message),
                        identifier == null ? "" : identifier[0], flags(message.getFlags())));
            }
            opened.close(false);
            return held;
        } catch (MessagingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The messages of a folder as their raw text, in UID order. */
    List<String> raw(String folder) {
        try (Client client = new Client()) {
            Folder opened = client.store.getFolder(folder);
            opened.open(Folder.READ_ONLY);
            List<String> raw = new ArrayList<>();
            for (Message message : opened.getMessages()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                message.writeTo(out);
                raw.add(out.toString(StandardCharsets.UTF_8));
            }
            opened.close(false);
            return raw;
        } catch (MessagingException | IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Sets a system flag on a message, as another mail program would. */
    void setFlag(String folder, long uid, Flags.Flag flag) {
        try (Client client = new Client()) {
            Folder opened = client.store.getFolder(folder);
            opened.open(Folder.READ_WRITE);
            ((UIDFolder) opened).getMessageByUID(uid).setFlag(flag, true);
            opened.close(false);
        } catch (MessagingException e) {
            throw new IllegalStateException(e);
        }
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

    /** A test's own connection to the server, apart from the effector's. */
    private final class Client implements AutoCloseable {

        private final Store store;

        private Client() throws MessagingException {
            store = Session.getInstance(new Properties()).getStore("imap");
            store.connect("127.0.0.1", port, USER, secret);
        }

        @Override
        public void close() throws MessagingException {
            store.close();
        }
    }
}
