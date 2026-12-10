package network.ike.kourier.mail.imap;

import network.ike.kourier.api.MailAdapter.MailFact;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Counts, over a scanned sample, how often the headers the Mail message pattern relies on are
 * absent or repeated, so the pattern can be settled on what real mail holds.
 *
 * <p>The counts are taken from each message's own bytes, not from the joined fields of its
 * fact. The report holds counts only: no header value, address, subject or message text.
 *
 * @param messages                  the number of messages in the sample
 * @param headers                   the counts for Message-ID, List-Id and
 *                                  Authentication-Results, in that order
 * @param reusedMessageIdentifiers  the number of messages whose Message-ID an earlier message
 *                                  in the sample already had
 */
public record HeaderReport(int messages, List<HeaderCount> headers, int reusedMessageIdentifiers) {

    /** The headers that are counted, in the report's order. */
    public static final List<String> COUNTED_HEADERS = List.of("Message-ID", "List-Id", "Authentication-Results");

    /**
     * How often one header occurs in the sample's messages. The three counts add up to the
     * number of messages.
     *
     * @param name     the header's name
     * @param absent   the messages that lack the header, or have it with no value
     * @param once     the messages that have the header exactly once
     * @param repeated the messages that have the header more than once
     */
    public record HeaderCount(String name, int absent, int once, int repeated) {
    }

    /**
     * Copies the list of counts, so the report cannot be changed after it is made.
     */
    public HeaderReport {
        headers = List.copyOf(headers);
    }

    /**
     * Counts the headers of a scanned sample.
     *
     * @param sample the facts a mail adapter reported, each with its whole message content
     * @return the report
     * @throws IOException if a message's header block cannot be parsed
     */
    public static HeaderReport of(Collection<MailFact> sample) throws IOException {
        int[][] counts = new int[COUNTED_HEADERS.size()][3];
        Set<String> identifiers = new HashSet<>();
        int reused = 0;
        for (MailFact fact : sample) {
            MessageHeaders headers = MessageHeaders.of(fact.messageContent());
            for (int i = 0; i < COUNTED_HEADERS.size(); i++) {
                counts[i][Math.min(headers.values(COUNTED_HEADERS.get(i)).size(), 2)]++;
            }
            String identifier = headers.messageIdentifier();
            if (!identifier.isEmpty() && !identifiers.add(identifier)) {
                reused++;
            }
        }
        List<HeaderCount> result = new ArrayList<>();
        for (int i = 0; i < COUNTED_HEADERS.size(); i++) {
            result.add(new HeaderCount(COUNTED_HEADERS.get(i), counts[i][0], counts[i][1], counts[i][2]));
        }
        return new HeaderReport(sample.size(), result, reused);
    }

    /**
     * The counts for one header.
     *
     * @param name the header's name, in any case
     * @return the counts
     * @throws IllegalArgumentException if the report does not count that header
     */
    public HeaderCount header(String name) {
        for (HeaderCount count : headers) {
            if (count.name().equalsIgnoreCase(name)) {
                return count;
            }
        }
        throw new IllegalArgumentException("The report does not count the header " + name + ".");
    }

    /**
     * The report as lines of text for a person to read.
     *
     * @return one line for the sample size, one for each header and one for reused Message-IDs
     */
    public String text() {
        StringBuilder text = new StringBuilder();
        text.append("Messages in the sample: ").append(messages).append('\n');
        for (HeaderCount count : headers) {
            text.append(count.name()).append(": absent in ").append(count.absent())
                    .append(", once in ").append(count.once())
                    .append(", repeated in ").append(count.repeated()).append('\n');
        }
        text.append("Messages with a Message-ID an earlier message had: ").append(reusedMessageIdentifiers)
                .append('\n');
        return text.toString();
    }
}
