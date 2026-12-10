package network.ike.kourier.mail.imap;

import jakarta.mail.Flags;
import network.ike.kourier.api.MailAdapter.MailFact;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The header report over a sample scanned from a real in-process IMAP server. */
class HeaderReportTest {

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
    void theReportCountsAbsentAndRepeatedHeaders() throws Exception {
        // 1: every header once.
        deliver(0,
                "Message-ID: <r1@mail.example.org>",
                "List-Id: <announce.example.org>",
                "Authentication-Results: mx.example.net; dkim=pass");
        // 2: no List-Id, Authentication-Results twice.
        deliver(1,
                "Message-ID: <r2@mail.example.org>",
                "Authentication-Results: mx.example.net; dkim=pass",
                "Authentication-Results: relay.example.org; spf=pass");
        // 3: no Message-ID, List-Id twice, Authentication-Results three times.
        deliver(2,
                "List-Id: <announce.example.org>",
                "List-Id: <other.example.org>",
                "Authentication-Results: a.example.net; dkim=pass",
                "Authentication-Results: b.example.net; dkim=pass",
                "Authentication-Results: c.example.net; dkim=pass");
        // 4: none of the three.
        deliver(3);
        // 5: Message-ID twice, and its first is the Message-ID of message 1.
        deliver(4,
                "Message-ID: <r1@mail.example.org>",
                "Message-ID: <r5@mail.example.org>");
        // 6: a Message-ID with no value counts as absent.
        deliver(5,
                "Message-ID: ",
                "List-Id: <announce.example.org>");

        List<MailFact> sample = server.adapter(List.of("INBOX"), "").scan(Instant.EPOCH);
        HeaderReport report = HeaderReport.of(sample);

        assertEquals(6, report.messages());
        assertEquals(new HeaderReport.HeaderCount("Message-ID", 3, 2, 1), report.header("Message-ID"));
        assertEquals(new HeaderReport.HeaderCount("List-Id", 3, 2, 1), report.header("list-id"));
        assertEquals(new HeaderReport.HeaderCount("Authentication-Results", 3, 1, 2),
                report.header("Authentication-Results"));
        assertEquals(1, report.reusedMessageIdentifiers());
        assertEquals(HeaderReport.COUNTED_HEADERS, report.headers().stream()
                .map(HeaderReport.HeaderCount::name).toList());
        for (HeaderReport.HeaderCount count : report.headers()) {
            assertEquals(report.messages(), count.absent() + count.once() + count.repeated());
        }
        assertThrows(IllegalArgumentException.class, () -> report.header("Subject"));
    }

    @Test
    void theReportTextHoldsCountsAndNoMessageText() throws Exception {
        deliver(0,
                "Message-ID: <r1@mail.example.org>",
                "Authentication-Results: mx.example.net; dkim=pass",
                "Authentication-Results: relay.example.org; spf=pass");

        String text = HeaderReport.of(server.adapter(List.of("INBOX"), "").scan(Instant.EPOCH)).text();

        assertEquals("Messages in the sample: 1\n"
                + "Message-ID: absent in 0, once in 1, repeated in 0\n"
                + "List-Id: absent in 1, once in 0, repeated in 0\n"
                + "Authentication-Results: absent in 0, once in 0, repeated in 1\n"
                + "Messages with a Message-ID an earlier message had: 0\n", text);
        assertFalse(text.contains("example.org"));
        assertTrue(HeaderReport.of(List.of()).text().startsWith("Messages in the sample: 0\n"));
    }

    private void deliver(int order, String... headers) throws Exception {
        String[] lines = new String[headers.length + 4];
        System.arraycopy(headers, 0, lines, 0, headers.length);
        lines[headers.length] = "From: sender@example.org";
        lines[headers.length + 1] = "Subject: Report sample " + order;
        lines[headers.length + 2] = "";
        lines[headers.length + 3] = "Body of sample " + order + ".";
        server.deliver("INBOX", ImapTestServer.message(lines), RECEIVED.plusSeconds(order), new Flags());
    }
}
