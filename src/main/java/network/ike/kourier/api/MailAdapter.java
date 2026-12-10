package network.ike.kourier.api;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Reads one mail store. Workstream: mail adapters, one for IMAP and one for Microsoft Graph.
 *
 * <p>An adapter reports what the store holds. A header the message does not have is an empty
 * string, never a guess.
 */
public interface MailAdapter {

    /**
     * Where a store keeps a message.
     *
     * @param account           the configured account name
     * @param storeKind         the Mail store kind concept
     * @param folder            the folder's name in the store
     * @param folderValidity    the IMAP UIDVALIDITY, or zero
     * @param messageNumber     the IMAP UID, or zero
     * @param immutableIdentifier the store's immutable identifier, or empty
     */
    record MailLocation(String account, UUID storeKind, String folder, long folderValidity,
                        long messageNumber, String immutableIdentifier) {
    }

    /**
     * One message as its headers give it, with the fields of the Mail message pattern in order.
     *
     * @param messageIdentifier     the Message-ID without angle brackets
     * @param subjectLine           the decoded Subject
     * @param sender                the From header
     * @param recipients            the To header, or empty
     * @param copiedRecipients      the Cc header, or empty
     * @param sentTime              the Date header's time
     * @param receivedTime          when the store received the message
     * @param listIdentifier        the List-Id header, or empty
     * @param authenticationResults the Authentication-Results header the owner's service added,
     *                              or empty
     * @param inReplyTo             the In-Reply-To header, or empty
     * @param threadReferences      the References header, or empty
     * @param otherHeaders          further headers triage reads, one per line
     * @param messageSize           the message's size in bytes
     * @param messageDigest         the SHA-256 hash of the message as the store returns it
     * @param location              where the store keeps the message now
     * @param ownerReplied          whether a message the owner sent refers to this one
     * @param replyMessageIdentifiers the Message-IDs of the owner's replies, or empty
     */
    record MailFact(String messageIdentifier, String subjectLine, String sender, String recipients,
                    String copiedRecipients, Instant sentTime, Instant receivedTime, String listIdentifier,
                    String authenticationResults, String inReplyTo, String threadReferences,
                    String otherHeaders, long messageSize, byte[] messageDigest, MailLocation location,
                    boolean ownerReplied, String replyMessageIdentifiers) {
    }

    /**
     * The messages the store received since a time, oldest first. Calling again with the same
     * time returns the same messages: launching is idempotent because a mail kourier's UUID
     * follows from the Message-ID.
     *
     * @param since the earliest received time
     * @return the messages
     * @throws IOException if the store cannot be read
     */
    List<MailFact> scan(Instant since) throws IOException;

    /**
     * Opens the whole message for a station that reads its text. The body is read from the
     * store when needed and is never copied to a kourier.
     *
     * @param location where the store keeps the message
     * @return the message bytes
     * @throws IOException if the message is no longer at the location
     */
    InputStream open(MailLocation location) throws IOException;
}
