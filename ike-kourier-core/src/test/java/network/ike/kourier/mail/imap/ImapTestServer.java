package network.ike.kourier.mail.imap;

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
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * A real in-process IMAP server for one invented account, on a port the system chooses on this
 * machine. Messages are put into its store as raw bytes, and its flags are read from the store
 * itself, so a test's own checks never touch the server over IMAP.
 */
final class ImapTestServer {

    /** The invented account's sign-in name. */
    static final String USER = "owner@example.net";

    /** The account name the settings give, written to each Mail store location. */
    static final String ACCOUNT = "example-imap";

    private final GreenMail greenMail;
    private final GreenMailUser user;
    private final String password;

    /** Starts the server and creates the account with a password invented for this run. */
    ImapTestServer() {
        greenMail = new GreenMail(ServerSetupTest.IMAP.dynamicPort());
        greenMail.start();
        password = UUID.randomUUID().toString();
        user = greenMail.setUser(USER, USER, password);
    }

    /** Stops the server. */
    void stop() {
        greenMail.stop();
    }

    /**
     * Settings that reach this server.
     *
     * @param folders    the folders to scan
     * @param sentFolder the sent folder, or the empty string
     * @return the settings
     */
    ImapSettings settings(List<String> folders, String sentFolder) {
        return new ImapSettings(ACCOUNT, "127.0.0.1", greenMail.getImap().getPort(), ImapSettings.Security.NONE,
                USER, folders, sentFolder);
    }

    /**
     * An adapter over this server.
     *
     * @param folders    the folders to scan
     * @param sentFolder the sent folder, or the empty string
     * @return the adapter
     */
    ImapMailAdapter adapter(List<String> folders, String sentFolder) {
        return new ImapMailAdapter(settings(folders, sentFolder), password());
    }

    /**
     * The supplier of the account's invented password.
     *
     * @return the supplier
     */
    Supplier<String> password() {
        return () -> password;
    }

    /**
     * Creates a folder in the account.
     *
     * @param name the folder's name
     */
    void createFolder(String name) throws Exception {
        greenMail.getManagers().getImapHostManager().createMailbox(user, name);
    }

    /**
     * Puts a message into a folder exactly as given.
     *
     * @param folder   the folder's name
     * @param raw      the whole message
     * @param received the received time the store records
     * @param flags    the flags the message starts with
     * @return the message's UID
     */
    long deliver(String folder, byte[] raw, Instant received, Flags flags) throws Exception {
        MimeMessage message = new MimeMessage(Session.getInstance(new Properties()), new ByteArrayInputStream(raw));
        return folder(folder).appendMessage(message, flags, Date.from(received));
    }

    /**
     * Moves a message from one folder to another in the store.
     *
     * @param from the folder the message is in
     * @param uid  the message's UID there
     * @param to   the folder to move it to
     * @return the message's UID in the new folder
     */
    long move(String from, long uid, String to) throws Exception {
        return folder(from).moveMessage(uid, folder(to));
    }

    /**
     * The flags of every message in a folder, as the store holds them.
     *
     * @param folder the folder's name
     * @return the flags as text, by UID
     */
    Map<Long, String> flags(String folder) {
        Map<Long, String> flags = new TreeMap<>();
        for (StoredMessage message : folder(folder).getMessages()) {
            Flags held = message.getFlags();
            flags.put(message.getUid(), List.of(held.getSystemFlags()).size() + " system flags, seen="
                    + held.contains(Flags.Flag.SEEN) + ", flagged=" + held.contains(Flags.Flag.FLAGGED)
                    + ", answered=" + held.contains(Flags.Flag.ANSWERED) + ", deleted="
                    + held.contains(Flags.Flag.DELETED) + ", draft=" + held.contains(Flags.Flag.DRAFT)
                    + ", recent=" + held.contains(Flags.Flag.RECENT) + ", user="
                    + List.of(held.getUserFlags()));
        }
        return flags;
    }

    /**
     * The UIDVALIDITY of a folder, as the store holds it.
     *
     * @param folder the folder's name
     * @return the value
     */
    long validity(String folder) {
        return folder(folder).getUidValidity();
    }

    private MailFolder folder(String name) {
        return greenMail.getManagers().getImapHostManager().getFolder(user, name);
    }

    /**
     * Joins lines into a message with the line endings mail uses.
     *
     * @param lines the message's lines
     * @return the message's bytes
     */
    static byte[] message(String... lines) {
        return (String.join("\r\n", lines) + "\r\n").getBytes(StandardCharsets.UTF_8);
    }
}
