package network.ike.kourier.station.app;

import network.ike.kourier.KourierException;
import network.ike.kourier.mail.imap.ImapSettings;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;

/**
 * The mailbox a station reads: how to reach it, the time from which its mail is read, how often it
 * is read, and the name its password is kept under in the Keychain.
 *
 * <p>A station reads a mailbox when its home has the file {@link StationHome#mail()}. One station of
 * a fleet reads a mailbox: two stations that read the same one would each launch a kourier for
 * the same message.
 *
 * <p>The file holds no password. It is a Java properties file: {@code account}, {@code host},
 * {@code port}, {@code security} ({@code TLS}, {@code STARTTLS} or {@code NONE}), {@code user}, one
 * {@code folder.<n>} line for each folder that is read, {@code sent.folder} (empty when the owner's
 * replies are not looked for), {@code since}, {@code scan.seconds} and {@code keychain.service}.
 *
 * @param imap            how the mailbox is reached and which folders are read
 * @param since           the earliest received time of a message the station launches a kourier
 *                        for; mail the mailbox received before it is left alone
 * @param scanInterval    the time between two scans of the mailbox
 * @param keychainService the service name of the Keychain item that holds the password; the
 *                        item's account is the mailbox's sign-in name
 */
public record StationMail(ImapSettings imap, Instant since, Duration scanInterval, String keychainService) {

    /** The Keychain service name a mailbox's password is kept under unless the file names another. */
    public static final String KEYCHAIN_SERVICE = "network.ike.kourier.mail";

    /** The time between two scans unless the file gives another. */
    public static final Duration SCAN_INTERVAL = Duration.ofMinutes(5);

    /** The shortest time between two scans, so that a mail server is never asked every few seconds. */
    public static final Duration SHORTEST_SCAN_INTERVAL = Duration.ofSeconds(30);

    /**
     * Checks the values.
     *
     * @throws IllegalArgumentException if the scan interval is shorter than
     *                                  {@link #SHORTEST_SCAN_INTERVAL} or the Keychain service name
     *                                  is blank
     */
    public StationMail {
        Objects.requireNonNull(imap, "imap");
        Objects.requireNonNull(since, "since");
        Objects.requireNonNull(scanInterval, "scanInterval");
        Objects.requireNonNull(keychainService, "keychainService");
        if (scanInterval.compareTo(SHORTEST_SCAN_INTERVAL) < 0) {
            throw new IllegalArgumentException("A mailbox is scanned no more often than every "
                    + SHORTEST_SCAN_INTERVAL.toSeconds() + " seconds, not every " + scanInterval.toSeconds() + ".");
        }
        if (keychainService.isBlank()) {
            throw new IllegalArgumentException("The Keychain item of a mailbox's password needs a service name.");
        }
    }

    /**
     * Reads a station's mail file.
     *
     * @param file the file
     * @return the mailbox, or empty when the file does not exist and the station reads none
     * @throws KourierException if the file cannot be read or a value is not what its line needs
     */
    public static Optional<StationMail> read(Path file) {
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            properties.load(reader);
        } catch (IOException e) {
            throw new KourierException("The station's mail file cannot be read: " + file, e);
        }
        try {
            List<String> folders = new ArrayList<>();
            for (int i = 1; properties.getProperty("folder." + i) != null; i++) {
                folders.add(properties.getProperty("folder." + i).strip());
            }
            ImapSettings imap = new ImapSettings(properties.getProperty("account", "").strip(),
                    properties.getProperty("host", "").strip(),
                    Integer.parseInt(properties.getProperty("port", "993").strip()),
                    ImapSettings.Security.valueOf(properties.getProperty("security", "TLS").strip()),
                    properties.getProperty("user", "").strip(), folders,
                    properties.getProperty("sent.folder", "").strip());
            String since = properties.getProperty("since");
            if (since == null || since.isBlank()) {
                throw new IllegalArgumentException("The line since is missing.");
            }
            return Optional.of(new StationMail(imap, Instant.parse(since.strip()),
                    Duration.ofSeconds(Long.parseLong(properties.getProperty("scan.seconds",
                            String.valueOf(SCAN_INTERVAL.toSeconds())).strip())),
                    properties.getProperty("keychain.service", KEYCHAIN_SERVICE).strip()));
        } catch (IllegalArgumentException | DateTimeParseException e) {
            throw new KourierException("The station's mail file has a value that cannot be read: " + file + ". "
                    + e.getMessage(), e);
        }
    }

    /**
     * Writes the mailbox to a file, replacing it, by a temporary file and a rename.
     *
     * @param file the file
     * @throws KourierException if the file cannot be written
     */
    public void write(Path file) {
        StringBuilder text = new StringBuilder();
        text.append("# The mailbox this station reads. This file holds no password: the password is in the\n");
        text.append("# Keychain of this Mac, under the service name below and the account name of the line user.\n");
        text.append("# The station reads the mailbox and never changes it. A change here takes effect when the\n");
        text.append("# station is started again.\n");
        line(text, "account", imap.account());
        line(text, "host", imap.host());
        line(text, "port", String.valueOf(imap.port()));
        line(text, "security", imap.security().name());
        line(text, "user", imap.user());
        for (int i = 0; i < imap.folders().size(); i++) {
            line(text, "folder." + (i + 1), imap.folders().get(i));
        }
        text.append("# The folder of sent mail, searched for the owner's replies. Empty: replies are not looked for.\n");
        line(text, "sent.folder", imap.sentFolder());
        text.append("# A kourier is launched for each message received at or after this time, and for no earlier one.\n");
        line(text, "since", since.toString());
        line(text, "scan.seconds", String.valueOf(scanInterval.toSeconds()));
        line(text, "keychain.service", keychainService);
        try {
            Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(temporary, text.toString(), StandardCharsets.UTF_8);
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new KourierException("The station's mail file cannot be written: " + file, e);
        }
    }

    /** One line of a properties file. A backslash is doubled, so the value is read back as it was. */
    static void line(StringBuilder text, String key, String value) {
        text.append(key).append('=').append(value.replace("\\", "\\\\")).append('\n');
    }
}
