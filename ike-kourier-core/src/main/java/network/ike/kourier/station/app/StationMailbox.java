package network.ike.kourier.station.app;

import network.ike.kourier.KourierException;
import network.ike.kourier.api.MailAdapter.MailFact;
import network.ike.kourier.mail.imap.HeaderReport;
import network.ike.kourier.mail.imap.ImapMailAdapter;
import network.ike.kourier.mail.imap.ImapSettings;
import network.ike.kourier.station.app.StationSettings.ServiceKind;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

/**
 * The mail verbs of a station's command: connect a mailbox, say how its reading stands, try the
 * sign-in without launching anything, and disconnect it.
 *
 * <p>Connecting is done in steps a person takes one at a time, so that nothing is read by
 * surprise: {@code mail-connect} writes the mail file and reads nothing; the person puts the
 * password in the Keychain; {@code mail-check} signs in, counts, launches nothing and changes
 * nothing; and the station reads the mailbox from the next time it is started.
 */
public final class StationMailbox {

    /** The most days of mail a check reads. */
    public static final int MOST_DAYS = 31;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private StationMailbox() {
    }

    /**
     * Writes the mail file of a station that reads no mailbox yet. The mailbox is reached with TLS
     * on port 993, the owner's replies are not looked for, and the since time is the time of this
     * call, so only mail received from now on becomes kouriers. Nothing is read.
     *
     * @param home    the station's home, set up
     * @param account the name the mailbox is given, written to each Mail store location
     * @param host    the IMAP server's host name
     * @param user    the sign-in name
     * @param folders the folders to read; INBOX when none is named
     * @param now     the time of the call
     * @return what was written and the steps that follow, for a person to read
     * @throws KourierException         if the station has no mail adapter service or reads a
     *                                  mailbox already
     * @throws IllegalArgumentException if a value is not one a mailbox can have
     */
    public static String connect(StationHome home, String account, String host, String user, List<String> folders,
                                 Instant now) {
        if (StationSettings.read(home.settings()).services().get(ServiceKind.MAIL_ADAPTER) == null) {
            throw new KourierException("Station " + home.name()
                    + " has no mail adapter service, so it cannot read a mailbox.");
        }
        Optional<StationMail> already = StationMail.read(home.mail());
        if (already.isPresent()) {
            throw new KourierException("Station " + home.name() + " already reads the mailbox "
                    + already.get().imap().account() + ". Disconnect it first with mail-disconnect.");
        }
        StationMail mail = new StationMail(new ImapSettings(account, host, 993, ImapSettings.Security.TLS, user,
                folders.isEmpty() ? List.of("INBOX") : folders, ""), now.truncatedTo(ChronoUnit.SECONDS),
                StationMail.SCAN_INTERVAL, StationMail.KEYCHAIN_SERVICE);
        mail.write(home.mail());
        String command = "kourier --station " + home.name();
        return String.join("\n",
                "Station " + home.name() + " is set to read the mailbox " + account + ": " + host + ", port 993, as "
                        + user + ", " + (mail.imap().folders().size() == 1 ? "folder " : "folders ")
                        + String.join(", ", mail.imap().folders()) + ".",
                "It will launch a kourier for each message received from " + mail.since()
                        + " on. Nothing is read yet.",
                "",
                "1. Put the mailbox's password in this Mac's Keychain. The command asks for it and does not show it:",
                "     " + KeychainPassword.of(null, mail).addCommand(),
                "2. Try the sign-in. This launches nothing and changes nothing in the mailbox:",
                "     " + command + " mail-check",
                "3. Start the station again. From then on it reads the mailbox every "
                        + mail.scanInterval().toMinutes() + " minutes:",
                "     " + command + " start",
                "",
                "The settings are in " + home.mail() + ". The port, the folders, the sent folder and the since time"
                        + " can be changed there.",
                "One station of a fleet reads a mailbox: connect it at this station only.");
    }

    /**
     * How the station's reading of its mailbox stands.
     *
     * @param home     the station's home
     * @param security the {@code security} executable, or null for the system's
     * @return one JSON object: whether a mailbox is connected, and when one is, its settings, whether
     *         its password is in the Keychain, how far it has been read and the last failure
     * @throws KourierException if the mail file has a value that cannot be read
     */
    public static String status(StationHome home, String security) {
        ObjectNode status = JSON.createObjectNode();
        status.put("station", home.name());
        Optional<StationMail> mail = StationMail.read(home.mail());
        status.put("connected", mail.isPresent());
        if (mail.isPresent()) {
            describe(status, mail.get(), MailScan.State.read(home.mailState()));
            status.put("passwordInKeychain", KeychainPassword.of(security, mail.get()).present());
        }
        return JSON.writeValueAsString(status);
    }

    /**
     * The mailbox's part of a station's status: its settings and how far it has been read. The
     * Keychain is not asked.
     *
     * @param home the station's home
     * @return the mailbox as a JSON object, or empty when the station reads none; a mail file that
     *         cannot be read gives an object whose {@code lastFailure} says so
     */
    static Optional<ObjectNode> summary(StationHome home) {
        ObjectNode node = JSON.createObjectNode();
        try {
            Optional<StationMail> mail = StationMail.read(home.mail());
            if (mail.isEmpty()) {
                return Optional.empty();
            }
            describe(node, mail.get(), MailScan.State.read(home.mailState()));
        } catch (KourierException e) {
            node.put("lastFailure", e.getMessage());
        }
        return Optional.of(node);
    }

    private static void describe(ObjectNode node, StationMail mail, MailScan.State state) {
        node.put("account", mail.imap().account());
        node.put("host", mail.imap().host());
        node.put("port", mail.imap().port());
        node.put("security", mail.imap().security().name());
        node.put("user", mail.imap().user());
        ArrayNode folders = node.putArray("folders");
        for (String folder : mail.imap().folders()) {
            folders.add(folder);
        }
        node.put("sentFolder", mail.imap().sentFolder());
        node.put("since", mail.since().toString());
        node.put("scanSeconds", mail.scanInterval().toSeconds());
        if (state.scannedThrough().isPresent()) {
            node.put("scannedThrough", state.scannedThrough().get().toString());
        } else {
            node.putNull("scannedThrough");
        }
        node.put("lastLaunched", state.lastLaunched());
        node.put("launched", state.launched());
        if (state.lastFailureAt().isPresent()) {
            node.put("lastFailureAt", state.lastFailureAt().get().toString());
        } else {
            node.putNull("lastFailureAt");
        }
        node.put("lastFailure", state.lastFailure());
    }

    /**
     * Signs in to the station's mailbox and counts the mail of the last days, to show that the
     * mailbox can be read and what its mail holds. Nothing is launched, the station is not touched,
     * and nothing in the mailbox is changed. The answer holds counts only: no subject, address or
     * message text.
     *
     * @param home     the station's home
     * @param days     how many days of mail to read, from 1 to {@link #MOST_DAYS}
     * @param security the {@code security} executable, or null for the system's
     * @param now      the time of the call
     * @return the counts for each folder and the header report, for a person to read
     * @throws KourierException         if the station reads no mailbox, the password cannot be had or
     *                                  the mailbox cannot be read
     * @throws IllegalArgumentException if the number of days is out of range
     */
    public static String check(StationHome home, int days, String security, Instant now) {
        StationMail mail = StationMail.read(home.mail()).orElseThrow(() -> new KourierException(
                "Station " + home.name() + " reads no mailbox. Connect one with mail-connect."));
        if (days < 1 || days > MOST_DAYS) {
            throw new IllegalArgumentException("A check reads the mail of 1 to " + MOST_DAYS + " days, not " + days
                    + ".");
        }
        ImapMailAdapter adapter = new ImapMailAdapter(mail.imap(), KeychainPassword.of(security, mail));
        StringBuilder text = new StringBuilder();
        try {
            List<MailFact> facts = adapter.scan(now.minus(Duration.ofDays(days)));
            text.append("Signed in to ").append(mail.imap().host()).append(" as ").append(mail.imap().user())
                    .append(".\n");
            text.append("Received in the last ").append(days == 1 ? "day" : days + " days").append(":\n");
            for (String folder : mail.imap().folders()) {
                int messages = 0;
                long bytes = 0;
                for (MailFact fact : facts) {
                    if (fact.location().folder().equals(folder)) {
                        messages++;
                        bytes += fact.messageSize();
                    }
                }
                text.append("  ").append(folder).append(": ").append(messages)
                        .append(messages == 1 ? " message, " : " messages, ").append(bytes).append(" bytes\n");
            }
            text.append(HeaderReport.of(facts).text());
            long fromSince = facts.stream().filter(fact -> !fact.receivedTime().isBefore(mail.since())).count();
            text.append("Received since ").append(mail.since()).append(", the time from which the station launches"
                    + " kouriers: ").append(fromSince).append(".\n");
        } catch (IOException e) {
            throw new KourierException(e.getMessage() == null ? "The mailbox could not be read." : e.getMessage(), e);
        }
        text.append("Nothing was launched, and nothing in the mailbox was changed.\n");
        return text.toString();
    }

    /**
     * Removes a station's mail file and its mail state, so the station reads no mailbox from the next
     * time it is started. The kouriers it launched stay, and so does the password in the Keychain.
     *
     * @param home the station's home
     * @return what was done and how to remove the password, for a person to read
     * @throws KourierException if the station reads no mailbox or a file cannot be removed
     */
    public static String disconnect(StationHome home) {
        StationMail mail = StationMail.read(home.mail()).orElseThrow(() -> new KourierException(
                "Station " + home.name() + " reads no mailbox."));
        try {
            Files.deleteIfExists(home.mail());
            Files.deleteIfExists(home.mailState());
        } catch (IOException e) {
            throw new KourierException("The station's mail file cannot be removed: " + home.mail(), e);
        }
        return "Station " + home.name() + " no longer reads the mailbox " + mail.imap().account()
                + ". The kouriers it launched stay. The password is still in the Keychain; remove it with: "
                + KeychainPassword.of(null, mail).deleteCommand();
    }
}
