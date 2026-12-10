package network.ike.kourier.service.language;

import network.ike.kourier.golden.GoldenKouriers;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** How a mail message is decoded and capped for a model. */
class MessageTextTest {

    private static byte[] bytes(String... lines) {
        return String.join("\r\n", lines).getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void theGoldenMessageIsItsHeadersAndItsBody() {
        MessageText text = MessageText.of(GoldenKouriers.message().messageContent());

        assertFalse(text.truncated());
        assertTrue(text.text().startsWith("Subject: Draft agenda for Thursday, can you confirm?\n"
                + "From: Dana Example <dana@example.org>\nTo: Owner Example <owner@example.net>\n"
                + "Date: Mon, 07 Dec 2026 15:32:10 +0000\n\nHello,"));
        assertTrue(text.text().endsWith("Thanks,\r\nDana"));
        assertFalse(text.text().contains("Authentication-Results"));
    }

    @Test
    void textPartsAreKeptAndAttachmentsAreLeftOut() {
        MessageText text = MessageText.of(bytes(
                "From: =?UTF-8?Q?Ren=C3=A9e?= <renee@example.org>",
                "Subject: Report",
                "MIME-Version: 1.0",
                "Content-Type: multipart/mixed; boundary=\"outer\"",
                "",
                "--outer",
                "Content-Type: multipart/alternative; boundary=\"inner\"",
                "",
                "--inner",
                "Content-Type: text/plain; charset=iso-8859-1",
                "Content-Transfer-Encoding: quoted-printable",
                "",
                "The report is attached, caf=E9 at noon?",
                "--inner",
                "Content-Type: text/html; charset=utf-8",
                "",
                "<html><body><p>HTML ONLY WORDS</p></body></html>",
                "--inner--",
                "--outer",
                "Content-Type: application/pdf; name=\"report.pdf\"",
                "Content-Disposition: attachment; filename=\"report.pdf\"",
                "Content-Transfer-Encoding: base64",
                "",
                "QVRUQUNITUVOVEJZVEVT",
                "--outer",
                "Content-Type: text/plain",
                "Content-Disposition: attachment; filename=\"notes.txt\"",
                "",
                "TEXT ATTACHMENT WORDS",
                "--outer",
                "Content-Type: image/png",
                "Content-Transfer-Encoding: base64",
                "",
                "SU5MSU5FSU1BR0U=",
                "--outer--",
                ""));

        assertTrue(text.text().startsWith("Subject: Report\nFrom: Renée <renee@example.org>\n\n"));
        assertTrue(text.text().contains("The report is attached, café at noon?"));
        assertFalse(text.text().contains("HTML ONLY WORDS"), "plain text is preferred to HTML");
        assertFalse(text.text().contains("QVRUQUNITUVOVEJZVEVT"));
        assertFalse(text.text().contains("ATTACHMENTBYTES"));
        assertFalse(text.text().contains("TEXT ATTACHMENT WORDS"));
        assertFalse(text.text().contains("INLINEIMAGE"));
        assertTrue(text.text().endsWith("[3 parts that are not text were left out.]"));
    }

    @Test
    void htmlIsUsedWithoutItsTagsWhenThereIsNoPlainText() {
        MessageText text = MessageText.of(bytes(
                "Subject: Sale",
                "MIME-Version: 1.0",
                "Content-Type: text/html; charset=utf-8",
                "",
                "<html><head><style>p { color: red; }</style></head>",
                "<body><p>Everything <b>must</b> go</p><script>track()</script></body></html>",
                ""));

        assertTrue(text.text().contains("Everything must go"));
        assertFalse(text.text().contains("<"));
        assertFalse(text.text().contains("color: red"));
        assertFalse(text.text().contains("track()"));
    }

    @Test
    void aLongMessageIsCutAndTheModelIsTold() {
        MessageText text = MessageText.of(bytes(
                "Subject: Long",
                "Content-Type: text/plain; charset=utf-8",
                "",
                "word ".repeat(10_000),
                ""));

        assertTrue(text.truncated());
        assertEquals(MessageText.LIMIT, text.text().length());
        assertTrue(ClaudeDispositionModel.userTurn(text)
                .contains("The message was longer than 20000 characters and was cut there."));
        assertFalse(ClaudeDispositionModel.userTurn(MessageText.capped("short")).contains("was cut there"));
    }
}
