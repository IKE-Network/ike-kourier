package network.ike.kourier.mail.imap;

import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.FetchProfile;
import jakarta.mail.Flags;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.UIDFolder;
import jakarta.mail.search.ComparisonTerm;
import jakarta.mail.search.ReceivedDateTerm;
import network.ike.kourier.Ids;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.api.MailAdapter;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.function.Supplier;

/**
 * Reads one IMAP account with Jakarta Mail and reports each message as a {@link MailFact}.
 *
 * <p><b>The store is never changed.</b> Every folder is opened read-only, which is the IMAP
 * {@code EXAMINE} command, and message bytes are fetched with {@code BODY.PEEK[]}, so a scan
 * sets no flag, the Seen flag included.
 *
 * <p><b>Drafts are not mail to triage.</b> A message that carries the IMAP Draft flag is left
 * out of every scan, in whatever folder it is. A draft is something the owner or an effector is
 * still writing, so an effector's reply draft never becomes a kourier of its own.
 *
 * <p><b>The content is the message as the store returns it.</b> The whole message is fetched
 * once, byte for byte. The digest is the SHA-256 of those bytes, the size is their count, and
 * every header field is read from those same bytes, so the fields and the content cannot
 * disagree.
 *
 * <p><b>Headers.</b> A value is unfolded and trimmed and otherwise left as the message has it.
 * Only the Subject has its encoded words decoded. A header the message lacks is the empty
 * string. A header the message repeats, such as several Authentication-Results, is given with
 * its values in the message's order, one per line. The Message identifier is the first
 * Message-ID without its angle brackets. A message with no Message-ID gets the identifier
 * {@code digest:} followed by the digest in hex. A message with no Date header, or one that
 * cannot be read, has the sent time {@link #NO_SENT_TIME}: a time field cannot be empty, and
 * the received time is not substituted, because that would be a guess.
 *
 * <p><b>Received time.</b> The received time is the IMAP INTERNALDATE, which has a resolution
 * of one second. {@link #scan(Instant)} narrows the search on the server by day, with a day to
 * spare, and then keeps exactly the messages received at or after the time asked for.
 *
 * <p><b>How Owner replied is found.</b> When the settings name a sent folder, each scan reads
 * the Message-ID, In-Reply-To and References headers of the messages in that folder whose
 * received time is no earlier than a day before the scan's time, since a reply cannot be sent
 * before the message it answers was received. The owner replied to a message when one of those
 * sent messages names its Message-ID in In-Reply-To or References. The Reply message
 * identifiers are the Message-IDs of those sent messages, without angle brackets, one per
 * line, in the sent folder's order. A message with no Message-ID cannot be named by a reply,
 * so it is reported as not replied to. When the settings name no sent folder, every message is
 * reported as not replied to. A sent folder that is named and does not exist is an error, not
 * an answer of "no reply".
 *
 * <p><b>Credentials.</b> The password comes from the supplier at each sign-in, is handed to
 * Jakarta Mail and is not kept. It is never logged, and no error message this class writes
 * contains it. Protocol tracing is left off.
 */
public final class ImapMailAdapter implements MailAdapter {

    /** The sent time of a message whose Date header is missing or cannot be read. */
    public static final Instant NO_SENT_TIME = Instant.EPOCH;

    /**
     * The further headers that are reported in the Other headers field, each as a
     * {@code Name: value} line in the message's order.
     */
    public static final List<String> OTHER_HEADERS = List.of("Reply-To", "List-Unsubscribe",
            "List-Unsubscribe-Post", "Precedence", "Auto-Submitted", "Return-Path", "X-Priority",
            "Importance");

    private static final Duration DAY = Duration.ofDays(1);
    private static final Instant LATEST_SEARCH_DATE = Instant.parse("9999-01-01T00:00:00Z");

    /** One message found by a scan, with what orders it among the others. */
    private record Found(MailFact fact, int folderIndex) {
    }

    private final ImapSettings settings;
    private final Supplier<String> password;

    /**
     * Makes an adapter for one account. Nothing is connected until {@link #scan(Instant)}.
     *
     * @param settings the account's connection settings and folder names
     * @param password supplies the password at each sign-in. It is asked once for each scan and
     *                 its answer is not kept.
     */
    public ImapMailAdapter(ImapSettings settings, Supplier<String> password) {
        this.settings = Objects.requireNonNull(settings, "settings");
        this.password = Objects.requireNonNull(password, "password");
    }

    /**
     * The settings the adapter reads with.
     *
     * @return the settings, which hold no credential
     */
    public ImapSettings settings() {
        return settings;
    }

    /**
     * The messages the configured folders received at or after a time, oldest first, then by
     * the order the settings name the folders, then by UID. The store is read and never
     * changed.
     *
     * @param since the earliest received time
     * @return one fact for each message, with its whole content
     * @throws IOException if the server cannot be reached, refuses the sign-in, lacks a
     *                     configured folder, or returns a message that cannot be read
     */
    @Override
    public List<MailFact> scan(Instant since) throws IOException {
        Objects.requireNonNull(since, "since");
        Store store = null;
        try {
            store = connect();
            Map<String, List<String>> replies = settings.looksForReplies() ? replies(store, since) : Map.of();
            List<Found> found = new ArrayList<>();
            for (int i = 0; i < settings.folders().size(); i++) {
                scanFolder(store, settings.folders().get(i), i, since, replies, found);
            }
            found.sort(Comparator.comparing((Found f) -> f.fact().receivedTime())
                    .thenComparingInt(Found::folderIndex)
                    .thenComparingLong(f -> f.fact().location().messageNumber()));
            List<MailFact> facts = new ArrayList<>();
            for (Found each : found) {
                facts.add(each.fact());
            }
            return facts;
        } catch (AuthenticationFailedException e) {
            throw new IOException("The IMAP server " + settings.host() + " refused the sign-in for account "
                    + settings.account() + ".");
        } catch (MessagingException e) {
            throw new IOException("The IMAP account " + settings.account() + " could not be read: "
                    + e.getMessage(), e);
        } finally {
            if (store != null) {
                try {
                    store.close();
                } catch (MessagingException e) {
                    // The scan's result does not depend on a clean sign-out.
                }
            }
        }
    }

    private Store connect() throws MessagingException {
        String protocol = settings.security() == ImapSettings.Security.TLS ? "imaps" : "imap";
        String prefix = "mail." + protocol + ".";
        Properties properties = new Properties();
        properties.setProperty("mail.store.protocol", protocol);
        properties.setProperty(prefix + "peek", "true");
        properties.setProperty(prefix + "connectiontimeout", "60000");
        properties.setProperty(prefix + "timeout", "120000");
        if (settings.security() != ImapSettings.Security.NONE) {
            properties.setProperty(prefix + "ssl.checkserveridentity", "true");
        }
        if (settings.security() == ImapSettings.Security.STARTTLS) {
            properties.setProperty(prefix + "starttls.enable", "true");
            properties.setProperty(prefix + "starttls.required", "true");
        }
        Store store = Session.getInstance(properties).getStore(protocol);
        store.connect(settings.host(), settings.port(), settings.user(), password.get());
        return store;
    }

    private void scanFolder(Store store, String name, int folderIndex, Instant since,
                            Map<String, List<String>> replies, List<Found> found)
            throws MessagingException, IOException {
        Folder folder = openReadOnly(store, name);
        try {
            UIDFolder uids = (UIDFolder) folder;
            long validity = uids.getUIDValidity();
            Message[] messages = since(folder, since);
            FetchProfile profile = new FetchProfile();
            profile.add(UIDFolder.FetchProfileItem.UID);
            profile.add(FetchProfile.Item.ENVELOPE);
            profile.add(FetchProfile.Item.FLAGS);
            folder.fetch(messages, profile);
            for (Message message : messages) {
                if (message.isSet(Flags.Flag.DRAFT)) {
                    continue;
                }
                Instant received = received(message, name);
                if (received.isBefore(since)) {
                    continue;
                }
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                message.writeTo(bytes);
                MailLocation location = new MailLocation(settings.account(), KourierTerm.IMAP_STORE.id(), name,
                        validity, uids.getUID(message), "");
                found.add(new Found(fact(bytes.toByteArray(), received, location, replies), folderIndex));
            }
        } finally {
            folder.close(false);
        }
    }

    /**
     * Builds the fact for one message from its bytes. Every header field is read from the bytes
     * given, so the fact is the same for the same bytes wherever they came from.
     *
     * @param content  the whole message, byte for byte
     * @param received when the store received the message
     * @param location where the store keeps the message
     * @param replies  for each Message-ID the owner replied to, the Message-IDs of the replies
     * @return the fact
     * @throws IOException if the message's header block cannot be parsed
     */
    static MailFact fact(byte[] content, Instant received, MailLocation location,
                         Map<String, List<String>> replies) throws IOException {
        MessageHeaders headers = MessageHeaders.of(content);
        byte[] digest = Ids.digest("SHA-256").digest(content);
        String identifier = headers.messageIdentifier();
        List<String> replied = identifier.isEmpty() ? null : replies.get(identifier);
        if (identifier.isEmpty()) {
            identifier = "digest:" + HexFormat.of().formatHex(digest);
        }
        return new MailFact(
                identifier,
                headers.subject(),
                headers.joined("From"),
                headers.joined("To"),
                headers.joined("Cc"),
                headers.sentTime().orElse(NO_SENT_TIME),
                received,
                headers.joined("List-Id"),
                headers.joined("Authentication-Results"),
                headers.joined("In-Reply-To"),
                headers.joined("References"),
                headers.lines(OTHER_HEADERS),
                content.length,
                digest,
                content,
                location,
                replied != null,
                replied == null ? "" : String.join("\n", replied));
    }

    /**
     * Reads the sent folder: for each Message-ID a sent message names in In-Reply-To or
     * References, the Message-IDs of the sent messages that name it.
     */
    private Map<String, List<String>> replies(Store store, Instant since) throws MessagingException, IOException {
        Map<String, List<String>> replies = new HashMap<>();
        Folder folder = openReadOnly(store, settings.sentFolder());
        try {
            Message[] sent = since(folder, since);
            FetchProfile profile = new FetchProfile();
            profile.add("Message-ID");
            profile.add("In-Reply-To");
            profile.add("References");
            folder.fetch(sent, profile);
            for (Message message : sent) {
                List<String> own = identifiers(message.getHeader("Message-ID"));
                List<String> named = identifiers(message.getHeader("In-Reply-To"));
                named.addAll(identifiers(message.getHeader("References")));
                for (String original : named) {
                    List<String> answers = replies.computeIfAbsent(original, key -> new ArrayList<>());
                    if (!own.isEmpty() && !answers.contains(own.getFirst())) {
                        answers.add(own.getFirst());
                    }
                }
            }
        } finally {
            folder.close(false);
        }
        return replies;
    }

    private static List<String> identifiers(String[] values) {
        List<String> identifiers = new ArrayList<>();
        if (values != null) {
            for (String value : values) {
                if (value != null) {
                    identifiers.addAll(MessageHeaders.identifiers(value));
                }
            }
        }
        return identifiers;
    }

    private static Folder openReadOnly(Store store, String name) throws MessagingException, IOException {
        Folder folder = store.getFolder(name);
        if (!folder.exists()) {
            throw new IOException("The IMAP account has no folder named " + name + ".");
        }
        folder.open(Folder.READ_ONLY);
        return folder;
    }

    /**
     * The messages of an open folder that may have been received at or after a time. The IMAP
     * search compares days and ignores the time of day and the time zone, so the search starts
     * a day early and the caller compares the exact received time.
     */
    private static Message[] since(Folder folder, Instant since) throws MessagingException {
        Optional<Date> day = searchDay(since);
        if (day.isEmpty()) {
            return folder.getMessages();
        }
        return folder.search(new ReceivedDateTerm(ComparisonTerm.GE, day.get()));
    }

    private static Optional<Date> searchDay(Instant since) {
        if (since.isBefore(Instant.EPOCH.plus(DAY).plus(DAY))) {
            return Optional.empty();
        }
        Instant bounded = since.isAfter(LATEST_SEARCH_DATE) ? LATEST_SEARCH_DATE : since;
        return Optional.of(Date.from(bounded.minus(DAY)));
    }

    private static Instant received(Message message, String folder) throws MessagingException, IOException {
        Date received = message.getReceivedDate();
        if (received == null) {
            throw new IOException("The IMAP server gave no received time for a message in " + folder + ".");
        }
        return received.toInstant();
    }
}
