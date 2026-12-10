package network.ike.kourier.station.scoring;

import java.util.Locale;
import java.util.Optional;

/**
 * What the scoring station groups settled kouriers by: the list a message came from, or, for a
 * message from no list, the address of its sender.
 *
 * @param kind  whether the value is a list or a sender
 * @param value the List identifier or the sender's address, in lower case
 */
public record HistoryKey(Kind kind, String value) implements Comparable<HistoryKey> {

    /** Which header field a history key was taken from. */
    public enum Kind {
        /** The value is the List identifier field. */
        LIST,
        /** The value is the address in the Sender field. */
        SENDER
    }

    /**
     * The history key of a message, from two of its clear header fields. A message with a List
     * identifier is grouped by the list, because a list's mail is handled alike whoever wrote
     * it. Any other message is grouped by its sender's address.
     *
     * <p>From either field the key takes the text between the last {@code <} and the
     * {@code >} after it when there is one, and the whole field otherwise, trimmed and in lower
     * case, so that {@code Dana Example <Dana@Example.org>} and {@code dana@example.org} are
     * one sender.
     *
     * @param sender         the Sender field's value
     * @param listIdentifier the List identifier field's value, empty for a message from no list
     * @return the key, or empty when both fields are blank
     */
    public static Optional<HistoryKey> of(String sender, String listIdentifier) {
        String list = address(listIdentifier);
        if (!list.isEmpty()) {
            return Optional.of(new HistoryKey(Kind.LIST, list));
        }
        String from = address(sender);
        if (!from.isEmpty()) {
            return Optional.of(new HistoryKey(Kind.SENDER, from));
        }
        return Optional.empty();
    }

    /**
     * Orders keys by kind, then by value, so that a history lists them the same way every time.
     *
     * @param other the key to compare with
     * @return a negative number, zero or a positive number as this key is before, equal to or
     *         after the other
     */
    @Override
    public int compareTo(HistoryKey other) {
        int byKind = kind.compareTo(other.kind);
        return byKind != 0 ? byKind : value.compareTo(other.value);
    }

    private static String address(String header) {
        String text = header == null ? "" : header.trim();
        int open = text.lastIndexOf('<');
        int close = text.indexOf('>', open + 1);
        if (open >= 0 && close > open) {
            text = text.substring(open + 1, close).trim();
        }
        return text.toLowerCase(Locale.ROOT);
    }
}
