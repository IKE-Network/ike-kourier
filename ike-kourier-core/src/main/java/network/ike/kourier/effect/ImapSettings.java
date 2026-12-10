package network.ike.kourier.effect;

import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * How an {@link ImapEffector} reaches one IMAP account. The settings hold no password: the
 * caller passes a supplier of it to the effector, and the effector asks for it at each
 * connection and keeps nothing.
 *
 * <p>An effector changes the owner's mailbox, so it is off unless {@code enabled} is true. The
 * five-argument constructor makes settings that are not enabled.
 *
 * @param account             the configured account name, the Mail account field of the Mail
 *                            store locations this effector acts on; never a password or token
 * @param host                the IMAP server's host name
 * @param port                the IMAP server's port
 * @param security            how the connection is protected
 * @param user                the name the account signs in with
 * @param enabled             whether the effector may change the store; when false every action
 *                            is refused and no connection is opened
 * @param ignoredCapabilities IMAP capabilities, such as {@code MOVE} or {@code UIDPLUS}, that
 *                            the effector treats as absent even when the server offers them,
 *                            for a server whose implementation of one is not to be relied on
 */
public record ImapSettings(String account, String host, int port, Security security, String user,
                           boolean enabled, Set<String> ignoredCapabilities) {

    /** How a connection to the server is protected. */
    public enum Security {
        /** TLS from the first byte, usually port 993. */
        IMPLICIT_TLS,
        /** A plain connection upgraded with STARTTLS before sign-in; the upgrade is required. */
        STARTTLS,
        /**
         * No protection. Accepted only for a server on this machine, such as a test server,
         * so that a password never crosses a network in the clear.
         */
        LOOPBACK_PLAINTEXT
    }

    /**
     * Checks the settings and normalizes the ignored capabilities to upper case.
     *
     * @throws NullPointerException     if a value is missing
     * @throws IllegalArgumentException if the port is out of range, or the connection is
     *                                  unprotected and the host is not this machine
     */
    public ImapSettings {
        Objects.requireNonNull(account, "account");
        Objects.requireNonNull(host, "host");
        Objects.requireNonNull(security, "security");
        Objects.requireNonNull(user, "user");
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("An IMAP port is between 1 and 65535.");
        }
        if (security == Security.LOOPBACK_PLAINTEXT && !isLoopback(host)) {
            throw new IllegalArgumentException(
                    "An unprotected connection is accepted only to localhost, 127.0.0.1 or ::1.");
        }
        Set<String> upper = new TreeSet<>();
        for (String capability : ignoredCapabilities) {
            upper.add(capability.toUpperCase(Locale.ROOT));
        }
        ignoredCapabilities = Set.copyOf(upper);
    }

    /**
     * Makes settings that are not enabled and ignore no capability.
     *
     * @param account  the configured account name
     * @param host     the IMAP server's host name
     * @param port     the IMAP server's port
     * @param security how the connection is protected
     * @param user     the name the account signs in with
     */
    public ImapSettings(String account, String host, int port, Security security, String user) {
        this(account, host, port, security, user, false, Set.of());
    }

    /**
     * These settings with the effector switched on or off.
     *
     * @param nowEnabled whether the effector may change the store
     * @return the changed settings
     */
    public ImapSettings withEnabled(boolean nowEnabled) {
        return new ImapSettings(account, host, port, security, user, nowEnabled, ignoredCapabilities);
    }

    /**
     * These settings with a set of capabilities the effector treats as absent.
     *
     * @param capabilities the capability names, in any letter case
     * @return the changed settings
     */
    public ImapSettings ignoring(Set<String> capabilities) {
        return new ImapSettings(account, host, port, security, user, enabled, capabilities);
    }

    private static boolean isLoopback(String host) {
        return host.equalsIgnoreCase("localhost") || host.equals("127.0.0.1") || host.equals("::1")
                || host.equals("[::1]");
    }
}
