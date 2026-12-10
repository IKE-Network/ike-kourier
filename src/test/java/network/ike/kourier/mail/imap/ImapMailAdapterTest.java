package network.ike.kourier.mail.imap;

import jakarta.mail.Flags;
import network.ike.kourier.Ids;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.api.MailAdapter.MailFact;
import network.ike.kourier.api.MailAdapter.MailLocation;
import network.ike.kourier.golden.GoldenKouriers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The IMAP adapter against a real in-process IMAP server. */
class ImapMailAdapterTest {

    private static final Instant RECEIVED = Instant.parse("2026-12-07T15:32:14Z");

    private ImapTestServer server;

    @BeforeEach
    void start() {
        server = new ImapTestServer();
    }

    @AfterEach
    void stop() {
        server.stop();
    }

    @Test
    void contentIsTheBytesDeliveredAndTheDigestMatches() throws Exception {
        byte[] raw = GoldenKouriers.message().messageContent();
        server.deliver("INBOX", raw, RECEIVED, new Flags());

        List<MailFact> facts = server.adapter(List.of("INBOX"), "").scan(Instant.EPOCH);

        assertEquals(1, facts.size());
        MailFact fact = facts.getFirst();
        assertArrayEquals(raw, fact.messageContent());
        assertArrayEquals(Ids.digest("SHA-256").digest(raw), fact.messageDigest());
        assertEquals(raw.length, fact.messageSize());
    }

    @Test
    void theGoldenMessageScansToTheGoldenFields() throws Exception {
        MailFact golden = GoldenKouriers.message();
        long uid = server.deliver("INBOX", golden.messageContent(), RECEIVED, new Flags());

        MailFact fact = server.adapter(List.of("INBOX"), "").scan(Instant.EPOCH).getFirst();

        assertEquals(golden.messageIdentifier(), fact.messageIdentifier());
        assertEquals(golden.subjectLine(), fact.subjectLine());
        assertEquals(golden.sender(), fact.sender());
        assertEquals(golden.recipients(), fact.recipients());
        assertEquals(golden.copiedRecipients(), fact.copiedRecipients());
        assertEquals(golden.sentTime(), fact.sentTime());
        assertEquals(golden.receivedTime(), fact.receivedTime());
        assertEquals(golden.listIdentifier(), fact.listIdentifier());
        assertEquals(golden.authenticationResults(), fact.authenticationResults());
        assertEquals(golden.inReplyTo(), fact.inReplyTo());
        assertEquals(golden.threadReferences(), fact.threadReferences());
        assertEquals(golden.otherHeaders(), fact.otherHeaders());
        assertEquals(golden.messageSize(), fact.messageSize());
        assertArrayEquals(golden.messageDigest(), fact.messageDigest());
        assertEquals(golden.ownerReplied(), fact.ownerReplied());
        assertEquals(golden.replyMessageIdentifiers(), fact.replyMessageIdentifiers());
        assertEquals(new MailLocation(ImapTestServer.ACCOUNT, KourierTerm.IMAP_STORE.id(), "INBOX",
                server.validity("INBOX"), uid, ""), fact.location());
    }

    @Test
    void aHeaderTheMessageLacksIsAnEmptyString() throws Exception {
        byte[] raw = ImapTestServer.message(
                "From: sender@example.org",
                "Message-ID: <bare-1@mail.example.org>",
                "",
                "No subject, no recipients, no date.");
        server.deliver("INBOX", raw, RECEIVED, new Flags());

        MailFact fact = server.adapter(List.of("INBOX"), "").scan(Instant.EPOCH).getFirst();

        assertEquals("bare-1@mail.example.org", fact.messageIdentifier());
        assertEquals("sender@example.org", fact.sender());
        assertEquals("", fact.subjectLine());
        assertEquals("", fact.recipients());
        assertEquals("", fact.copiedRecipients());
        assertEquals("", fact.listIdentifier());
        assertEquals("", fact.authenticationResults());
        assertEquals("", fact.inReplyTo());
        assertEquals("", fact.threadReferences());
        assertEquals("", fact.otherHeaders());
        assertEquals("", fact.replyMessageIdentifiers());
        assertFalse(fact.ownerReplied());
        assertEquals(ImapMailAdapter.NO_SENT_TIME, fact.sentTime());
        assertEquals(RECEIVED, fact.receivedTime());
    }

    @Test
    void aMessageWithNoMessageIdIsIdentifiedByItsDigest() throws Exception {
        byte[] raw = ImapTestServer.message(
                "From: sender@example.org",
                "To: owner@example.net",
                "Subject: No identifier",
                "",
                "This message has no Message-ID header.");
        server.deliver("INBOX", raw, RECEIVED, new Flags());

        MailFact fact = server.adapter(List.of("INBOX"), "").scan(Instant.EPOCH).getFirst();

        assertEquals("digest:" + HexFormat.of().formatHex(Ids.digest("SHA-256").digest(raw)),
                fact.messageIdentifier());
        assertArrayEquals(raw, fact.messageContent());
    }

    @Test
    void repeatedAndFoldedHeadersAreJoinedInOrderOnePerLine() throws Exception {
        byte[] raw = ImapTestServer.message(
                "Authentication-Results: mx.example.net; dkim=pass header.d=example.org",
                "Authentication-Results: relay.example.org;",
                " spf=pass smtp.mailfrom=example.org",
                "Message-ID: <repeat-1@mail.example.org>",
                "Date: Mon, 07 Dec 2026 15:32:10 +0000",
                "From: List Example <list@example.org>",
                "To: owner@example.net",
                "Cc: Second Example <second@example.org>",
                "Subject: =?UTF-8?Q?Caf=C3=A9_minutes?=",
                "List-Id: Example announcements <announce.example.org>",
                "List-Unsubscribe: <mailto:leave@example.org>",
                "Precedence: list",
                "In-Reply-To: <earlier-1@mail.example.org>",
                "References: <first-1@mail.example.org>",
                " <earlier-1@mail.example.org>",
                "",
                "Body.");
        server.deliver("INBOX", raw, RECEIVED, new Flags());

        MailFact fact = server.adapter(List.of("INBOX"), "").scan(Instant.EPOCH).getFirst();

        assertEquals("mx.example.net; dkim=pass header.d=example.org\n"
                + "relay.example.org; spf=pass smtp.mailfrom=example.org", fact.authenticationResults());
        assertEquals("Café minutes", fact.subjectLine());
        assertEquals("Second Example <second@example.org>", fact.copiedRecipients());
        assertEquals("Example announcements <announce.example.org>", fact.listIdentifier());
        assertEquals("<earlier-1@mail.example.org>", fact.inReplyTo());
        assertEquals("<first-1@mail.example.org> <earlier-1@mail.example.org>", fact.threadReferences());
        assertEquals("List-Unsubscribe: <mailto:leave@example.org>\nPrecedence: list", fact.otherHeaders());
        assertEquals(Instant.parse("2026-12-07T15:32:10Z"), fact.sentTime());
    }

    @Test
    void aDraftIsLeftOutOfAScanInAnyFolder() throws Exception {
        Flags draft = new Flags(Flags.Flag.DRAFT);
        server.createFolder("Drafts");
        server.deliver("INBOX", numbered(1), RECEIVED, new Flags());
        server.deliver("INBOX", numbered(2), RECEIVED.plusSeconds(1), draft);
        server.deliver("Drafts", numbered(3), RECEIVED.plusSeconds(2), draft);
        Map<Long, String> before = server.flags("INBOX");
        ImapMailAdapter adapter = server.adapter(List.of("INBOX", "Drafts"), "");

        assertEquals(List.of("n1@mail.example.org"), identifiers(adapter.scan(Instant.EPOCH)));
        assertEquals(before, server.flags("INBOX"));
    }

    @Test
    void aScanReturnsMessagesReceivedAtOrAfterTheTimeOldestFirst() throws Exception {
        Instant early = Instant.parse("2026-12-01T08:00:00Z");
        Instant middle = Instant.parse("2026-12-05T08:00:00Z");
        Instant late = Instant.parse("2026-12-07T08:00:00Z");
        server.deliver("INBOX", numbered(3), late, new Flags());
        server.deliver("INBOX", numbered(1), early, new Flags());
        server.deliver("INBOX", numbered(2), middle, new Flags());
        ImapMailAdapter adapter = server.adapter(List.of("INBOX"), "");

        assertEquals(List.of("n1@mail.example.org", "n2@mail.example.org", "n3@mail.example.org"),
                identifiers(adapter.scan(Instant.EPOCH)));
        assertEquals(List.of("n2@mail.example.org", "n3@mail.example.org"), identifiers(adapter.scan(middle)));
        assertEquals(List.of("n3@mail.example.org"), identifiers(adapter.scan(middle.plusSeconds(1))));
        assertEquals(List.of(), identifiers(adapter.scan(late.plusSeconds(1))));
        assertEquals(identifiers(adapter.scan(middle)), identifiers(adapter.scan(middle)));
    }

    @Test
    void theOwnerRepliedWhenASentMessageNamesTheMessage() throws Exception {
        server.createFolder("Sent");
        server.deliver("INBOX", numbered(1), RECEIVED, new Flags());
        server.deliver("INBOX", numbered(2), RECEIVED.plusSeconds(1), new Flags());
        server.deliver("INBOX", numbered(3), RECEIVED.plusSeconds(2), new Flags());
        server.deliver("Sent", ImapTestServer.message(
                "Message-ID: <reply-a@mail.example.net>",
                "From: owner@example.net",
                "To: sender@example.org",
                "Subject: Re: Message 1",
                "In-Reply-To: <n1@mail.example.org>",
                "",
                "First answer."), RECEIVED.plusSeconds(60), new Flags());
        server.deliver("Sent", ImapTestServer.message(
                "Message-ID: <reply-b@mail.example.net>",
                "From: owner@example.net",
                "To: sender@example.org",
                "Subject: Re: Message 1",
                "References: <n3@mail.example.org> <n1@mail.example.org>",
                "",
                "Second answer."), RECEIVED.plusSeconds(120), new Flags());

        List<MailFact> facts = server.adapter(List.of("INBOX"), "Sent").scan(Instant.EPOCH);

        assertTrue(facts.get(0).ownerReplied());
        assertEquals("reply-a@mail.example.net\nreply-b@mail.example.net", facts.get(0).replyMessageIdentifiers());
        assertFalse(facts.get(1).ownerReplied());
        assertEquals("", facts.get(1).replyMessageIdentifiers());
        assertTrue(facts.get(2).ownerReplied());
        assertEquals("reply-b@mail.example.net", facts.get(2).replyMessageIdentifiers());

        MailFact unlooked = server.adapter(List.of("INBOX"), "").scan(Instant.EPOCH).getFirst();
        assertFalse(unlooked.ownerReplied());
    }

    @Test
    void aScanChangesNoFlagOnTheServer() throws Exception {
        Flags flagged = new Flags(Flags.Flag.FLAGGED);
        flagged.add("triage-pending");
        server.createFolder("Sent");
        server.deliver("INBOX", numbered(1), RECEIVED, new Flags());
        server.deliver("INBOX", numbered(2), RECEIVED.plusSeconds(1), flagged);
        server.deliver("Sent", numbered(3), RECEIVED.plusSeconds(2), new Flags());
        Map<Long, String> inboxBefore = server.flags("INBOX");
        Map<Long, String> sentBefore = server.flags("Sent");
        assertEquals(2, inboxBefore.size());
        assertTrue(inboxBefore.get(1L).contains("seen=false"), inboxBefore.toString());

        ImapMailAdapter adapter = server.adapter(List.of("INBOX"), "Sent");
        assertEquals(2, adapter.scan(Instant.EPOCH).size());
        assertEquals(2, adapter.scan(Instant.EPOCH).size());

        assertEquals(inboxBefore, server.flags("INBOX"));
        assertEquals(sentBefore, server.flags("Sent"));
    }

    @Test
    void aRefusedSignInIsAnErrorThatDoesNotCarryThePassword() {
        String wrong = "wrong-" + java.util.UUID.randomUUID();
        ImapMailAdapter adapter = new ImapMailAdapter(server.settings(List.of("INBOX"), ""), () -> wrong);

        IOException refused = assertThrows(IOException.class, () -> adapter.scan(Instant.EPOCH));

        assertFalse(String.valueOf(refused).contains(wrong));
        assertTrue(refused.getMessage().contains("refused the sign-in"), refused.getMessage());
    }

    @Test
    void aFolderTheAccountLacksIsAnError() {
        assertThrows(IOException.class,
                () -> server.adapter(List.of("No such folder"), "").scan(Instant.EPOCH));
        assertThrows(IOException.class,
                () -> server.adapter(List.of("INBOX"), "No sent folder").scan(Instant.EPOCH));
    }

    private static byte[] numbered(int number) {
        return ImapTestServer.message(
                "Message-ID: <n" + number + "@mail.example.org>",
                "Date: Mon, 07 Dec 2026 15:32:10 +0000",
                "From: sender@example.org",
                "To: owner@example.net",
                "Subject: Message " + number,
                "",
                "Body of message " + number + ".");
    }

    private static List<String> identifiers(List<MailFact> facts) {
        return facts.stream().map(MailFact::messageIdentifier).toList();
    }
}
