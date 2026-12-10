package network.ike.kourier.mail.imap;

import jakarta.mail.Header;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetHeaders;
import jakarta.mail.internet.MailDateFormat;
import jakarta.mail.internet.MimeUtility;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.text.ParseException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.Enumeration;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The header block of one message, read from the message's own bytes, so that every header
 * field of a kourier comes from the same bytes as its content.
 *
 * <p>A value is unfolded and trimmed and otherwise left as the message has it. A header that
 * is present with no value counts as absent.
 */
final class MessageHeaders {

    private static final Pattern BRACKETED = Pattern.compile("<([^<>\\s]+)>");

    private final InternetHeaders headers;

    private MessageHeaders(InternetHeaders headers) {
        this.headers = headers;
    }

    /**
     * Reads the header block of a message.
     *
     * @param message the whole message, or at least its header block
     * @return the headers
     * @throws IOException if the header block cannot be parsed
     */
    static MessageHeaders of(byte[] message) throws IOException {
        try {
            return new MessageHeaders(new InternetHeaders(new ByteArrayInputStream(message), true));
        } catch (MessagingException e) {
            throw new IOException("A message's headers could not be parsed: " + e.getMessage(), e);
        }
    }

    /**
     * Every value of a header, in the order the message has them.
     *
     * @param name the header's name, in any case
     * @return the values that are not blank, unfolded and trimmed
     */
    List<String> values(String name) {
        List<String> values = new ArrayList<>();
        String[] raw = headers.getHeader(name);
        if (raw == null) {
            return values;
        }
        for (String value : raw) {
            String unfolded = unfold(value);
            if (!unfolded.isEmpty()) {
                values.add(unfolded);
            }
        }
        return values;
    }

    /**
     * The values of a header joined in order, one per line.
     *
     * @param name the header's name
     * @return the joined values, or the empty string when the message lacks the header
     */
    String joined(String name) {
        return String.join("\n", values(name));
    }

    /**
     * The first Message-ID, without angle brackets.
     *
     * @return the identifier, or the empty string when the message has none
     */
    String messageIdentifier() {
        List<String> values = values("Message-ID");
        if (values.isEmpty()) {
            return "";
        }
        List<String> identifiers = identifiers(values.getFirst());
        return identifiers.isEmpty() ? "" : identifiers.getFirst();
    }

    /**
     * The Subject with its encoded words decoded. Repeated Subject headers are joined, one per
     * line.
     *
     * @return the subject, or the empty string when the message has none
     */
    String subject() {
        List<String> decoded = new ArrayList<>();
        for (String value : values("Subject")) {
            try {
                decoded.add(MimeUtility.decodeText(value));
            } catch (UnsupportedEncodingException e) {
                decoded.add(value);
            }
        }
        return String.join("\n", decoded);
    }

    /**
     * The time the first Date header gives.
     *
     * @return the time, or empty when the message has no Date header or it cannot be read
     */
    Optional<Instant> sentTime() {
        List<String> values = values("Date");
        if (values.isEmpty()) {
            return Optional.empty();
        }
        try {
            Date date = new MailDateFormat().parse(values.getFirst());
            return date == null ? Optional.empty() : Optional.of(date.toInstant());
        } catch (ParseException | RuntimeException e) {
            return Optional.empty();
        }
    }

    /**
     * The headers with one of the given names, as {@code Name: value} lines in the order the
     * message has them.
     *
     * @param names the header names to keep, compared without regard to case
     * @return the lines joined by line feeds, or the empty string when the message has none
     */
    String lines(Collection<String> names) {
        List<String> lines = new ArrayList<>();
        Enumeration<Header> all = headers.getAllHeaders();
        while (all.hasMoreElements()) {
            Header header = all.nextElement();
            for (String name : names) {
                if (name.equalsIgnoreCase(header.getName())) {
                    String value = unfold(header.getValue());
                    if (!value.isEmpty()) {
                        lines.add(header.getName() + ": " + value);
                    }
                }
            }
        }
        return String.join("\n", lines);
    }

    /**
     * The message identifiers a header value names, without angle brackets, in order.
     *
     * @param value the value of a Message-ID, In-Reply-To or References header
     * @return the identifiers
     */
    static List<String> identifiers(String value) {
        List<String> identifiers = new ArrayList<>();
        Matcher matcher = BRACKETED.matcher(value);
        while (matcher.find()) {
            identifiers.add(matcher.group(1));
        }
        if (identifiers.isEmpty()) {
            for (String token : value.trim().split("[\\s,]+")) {
                if (!token.isEmpty()) {
                    identifiers.add(token);
                }
            }
        }
        return identifiers;
    }

    private static String unfold(String value) {
        return value == null ? "" : MimeUtility.unfold(value).trim();
    }
}
