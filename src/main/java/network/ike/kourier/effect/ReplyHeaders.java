package network.ike.kourier.effect;

import java.util.Objects;

/**
 * The header fields of a message that a reply draft is made from, as the Mail message pattern
 * keeps them in the clear. No body text is among them.
 *
 * @param messageIdentifier the Message identifier: the Message-ID without angle brackets, or
 *                          {@code digest:} and a digest for a message that has none
 * @param subjectLine       the decoded Subject
 * @param sender            the From header
 * @param threadReferences  the References header, or empty
 */
public record ReplyHeaders(String messageIdentifier, String subjectLine, String sender,
                           String threadReferences) {

    /**
     * Checks that every value is present.
     *
     * @throws NullPointerException if a value is missing; a header a message lacks is an empty
     *                              string
     */
    public ReplyHeaders {
        Objects.requireNonNull(messageIdentifier, "messageIdentifier");
        Objects.requireNonNull(subjectLine, "subjectLine");
        Objects.requireNonNull(sender, "sender");
        Objects.requireNonNull(threadReferences, "threadReferences");
    }
}
