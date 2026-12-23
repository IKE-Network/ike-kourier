package network.ike.kourier.curator;

import network.ike.kourier.mail.reading.MailReading;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * A kourier that waits for the curator, as a person reads it: the message, opened with the
 * curator's key, and the recommendations that stand on it, most preferred first.
 *
 * @param kourier     the kourier's UUID
 * @param subject     the message's subject line
 * @param sender      the message's sender
 * @param received    when the message was received
 * @param text        the message's text, with its headers, as the services read it
 * @param truncated   whether the text was cut short
 * @param reading     the message as a person reads it: its headers decoded and its body as blocks
 * @param authenticationResults what the owner's mail service found about the sender, as the message
 *                    records it; the empty string when it records nothing
 * @param round       the number of the round that surfaced it to the curator
 * @param commits     the number of commits the kourier has
 * @param suggestions the recommendations that stand, in the order the turn rules prefer
 */
public record WaitingKourier(UUID kourier, String subject, String sender, Instant received, String text,
                             boolean truncated, MailReading reading, String authenticationResults, long round,
                             int commits,
                             List<Suggestion> suggestions) {

    /**
     * Checks every value is present and copies the suggestions.
     *
     * @param kourier     the kourier
     * @param subject     the subject
     * @param sender      the sender
     * @param received    the received time
     * @param text        the text
     * @param truncated   whether it was cut short
     * @param reading     the reading
     * @param authenticationResults the mail service's findings
     * @param round       the round
     * @param commits     the commit count
     * @param suggestions the suggestions
     */
    public WaitingKourier {
        Objects.requireNonNull(kourier, "kourier");
        Objects.requireNonNull(subject, "subject");
        Objects.requireNonNull(sender, "sender");
        Objects.requireNonNull(received, "received");
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(reading, "reading");
        Objects.requireNonNull(authenticationResults, "authenticationResults");
        suggestions = List.copyOf(suggestions);
    }
}
