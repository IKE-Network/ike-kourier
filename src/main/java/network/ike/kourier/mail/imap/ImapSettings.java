package network.ike.kourier.mail.imap;

import java.util.List;

/**
 * How to reach one IMAP account and which folders to read. The settings hold no credential:
 * the password is supplied separately, at the moment of each sign-in.
 *
 * @param account    the configured account name, written to each Mail store location
 * @param host       the IMAP server's host name
 * @param port       the IMAP server's port
 * @param security   how the connection is protected
 * @param user       the sign-in name
 * @param folders    the folders to scan for messages, in the order they are read
 * @param sentFolder the folder that holds the messages the owner sent, searched for replies, or
 *                   the empty string when replies are not looked for
 */
public record ImapSettings(String account, String host, int port, Security security, String user,
                           List<String> folders, String sentFolder) {

    /** How an IMAP connection is protected. */
    public enum Security {
        /** TLS from the first byte, the {@code imaps} protocol, usually port 993. */
        TLS,
        /** A plain connection that must be upgraded with STARTTLS before the sign-in. */
        STARTTLS,
        /** No protection. Allowed only for a server on this machine, such as a test server. */
        NONE
    }

    /**
     * Checks the settings. An unprotected connection is refused unless the host is this
     * machine, so that a password is never sent in the clear across a network.
     *
     * @throws IllegalArgumentException if a value is missing, the port is out of range, no folder
     *                                  is named, or an unprotected connection is asked for to a
     *                                  host other than this machine
     */
    public ImapSettings {
        if (account == null || account.isBlank() || host == null || host.isBlank()
                || user == null || user.isBlank() || security == null || sentFolder == null
                || folders == null) {
            throw new IllegalArgumentException("IMAP settings need an account, a host, a user, a security"
                    + " choice, the folders to scan and a sent folder name, which may be empty.");
        }
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("An IMAP port is between 1 and 65535, not " + port + ".");
        }
        folders = List.copyOf(folders);
        if (folders.isEmpty() || folders.stream().anyMatch(String::isBlank)) {
            throw new IllegalArgumentException("IMAP settings name at least one folder to scan.");
        }
        if (security == Security.NONE && !isThisMachine(host)) {
            throw new IllegalArgumentException("An unprotected IMAP connection is allowed only to this"
                    + " machine, not to " + host + ".");
        }
    }

    /**
     * Whether replies are looked for in a sent folder.
     *
     * @return true when a sent folder is named
     */
    public boolean looksForReplies() {
        return !sentFolder.isBlank();
    }

    private static boolean isThisMachine(String host) {
        return host.equalsIgnoreCase("localhost") || host.equals("127.0.0.1") || host.equals("::1")
                || host.equals("[::1]");
    }
}
