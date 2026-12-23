package network.ike.kourier.mail.reading;

import network.ike.kourier.mail.pictures.Png;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Invented messages, of the sorts a mailbox receives, read into what a person reads. */
class MailReaderTest {

    private static byte[] message(String... lines) {
        return String.join("\r\n", lines).getBytes(StandardCharsets.UTF_8);
    }

    private static List<String> texts(Body body) {
        List<String> texts = new ArrayList<>();
        for (Block block : body.blocks()) {
            texts.add(block.kind() == Block.Kind.RULE ? "----" : block.text());
        }
        return texts;
    }

    private static Run run(Body body, String text) {
        for (Block block : body.blocks()) {
            for (Run run : block.runs()) {
                if (run.text().strip().equals(text.strip())) {
                    return run;
                }
            }
        }
        throw new AssertionError("No run \"" + text + "\" in " + texts(body));
    }

    private static Block block(Body body, String text) {
        for (Block block : body.blocks()) {
            if (block.text().equals(text)) {
                return block;
            }
        }
        throw new AssertionError("No block \"" + text + "\" in " + texts(body));
    }

    /** A designed message as a mailing list sends one: a layout of tables, with a plain form beside it. */
    static final String[] NEWSLETTER = {
            "From: =?UTF-8?Q?Caf=C3=A9_Example?= <news@example.org>",
            "To: Owner Example <owner@example.net>",
            "Reply-To: replies@example.org",
            "Subject: =?UTF-8?B?V2ludGVyIG5ld3Mg4oCTIHRocmVlIHRoaW5ncw==?=",
            "Date: Wed, 23 Dec 2026 09:15:00 -0800",
            "List-Id: Winter news <winter.example.org>",
            "MIME-Version: 1.0",
            "Content-Type: multipart/alternative; boundary=\"alt\"",
            "",
            "--alt",
            "Content-Type: text/plain; charset=utf-8",
            "",
            "Winter news",
            "",
            "Three things this month.",
            "Read more: https://example.org/news/2026/12/winter?utm_source=list&utm_medium=email&id=0123456789abcdef0123456789abcdef",
            "",
            "--alt",
            "Content-Type: text/x-amp-html; charset=utf-8",
            "",
            "<!doctype html><html amp4email><body>An interactive form nobody reads here.</body></html>",
            "--alt",
            "Content-Type: text/html; charset=utf-8",
            "",
            "<!doctype html><html><head><title>Not shown</title>",
            "<style>.preview{display:none} .wide{color:#333}",
            "@media (max-width:600px){ .wide{display:none} .narrow{display:block} }</style>",
            "<script>alert('never run')</script></head><body>",
            "<div style=\"display:none;max-height:0;overflow:hidden\">Hidden preview line&zwnj;&nbsp;&#847;&zwnj;&nbsp;</div>",
            "<span class=\"preview\">Hidden by the style sheet</span>",
            "<!--[if mso]><table><tr><td>Only for one mail program</td></tr></table><![endif]-->",
            "<table width=\"100%\"><tr><td align=\"center\"><table width=\"600\"><tbody><tr><td>",
            "<a href=\"https://example.org/\"><img src=\"https://example.org/logo.png\" alt=\"Caf&eacute; Example\" width=\"120\"></a>",
            "<img src=\"https://track.example.org/open?id=42\" width=\"1\" height=\"1\" alt=\"\">",
            "<img src=\"https://example.org/spacer.gif\" alt=\"\" width=\"600\" height=\"20\">",
            "<h1 class=\"wide\">Winter   news</h1>",
            "<p>Three things this month, <b>one of them</b> <em>new</em> &amp; one <s>cancelled</s>.</p>",
            "<ul><li>Opening hours</li><li><p>The <a href=\"https://example.org/menu\">winter menu</a></p></li></ul>",
            "<ol start=\"3\"><li>Third</li><li>Fourth</li></ol>",
            "<table><tr><th>Item</th><th>Price</th></tr><tr><td>Coffee</td><td>$4.00</td></tr></table>",
            "<p>Sign in at <a href=\"https://login.example.net/session\">www.example.org</a> or write to",
            "<a href=\"mailto:someone@example.com?subject=Hello\">help@example.org</a>.</p>",
            "<p><a href=\"javascript:alert(1)\">Not a link</a> and <a href=\"https://example.org/a\"><img src=\"https://example.org/b.png\"></a></p>",
            "<blockquote><p>A customer wrote:<br>It was good.</p><blockquote>And before that.</blockquote></blockquote>",
            "<hr><pre>  kept\n    as  written</pre>",
            "<p>First line<br>second line<br><br>a new paragraph</p>",
            "</td></tr></tbody></table></td></tr></table>",
            "</body></html>",
            "--alt--",
            ""};

    @Test
    void aDesignedMessageIsReadAsItsWordsInOrder() {
        MailReading reading = MailReader.read(message(NEWSLETTER));

        assertEquals("Winter news – three things", reading.subject());
        assertEquals(List.of(new Correspondent("Café Example", "news@example.org")), reading.from());
        assertEquals(List.of(new Correspondent("Owner Example", "owner@example.net")), reading.to());
        assertEquals(List.of(new Correspondent("", "replies@example.org")), reading.replyTo());
        assertEquals(Optional.of(Instant.parse("2026-12-23T17:15:00Z")), reading.sent());
        assertEquals("Winter news", reading.mailingList());
        assertTrue(reading.twoForms());
        assertEquals(List.of(), reading.attachments());

        assertEquals(List.of(
                // The logo, by its description, and after it the place of a picture that has none.
                "Café Example ",
                "Winter news",
                "Three things this month, one of them new & one cancelled.",
                "Opening hours",
                "The winter menu",
                "Third",
                "Fourth",
                "Item  ·  Price",
                "Coffee  ·  $4.00",
                "Sign in at www.example.org or write to help@example.org.",
                "Not a link and ",
                "A customer wrote:\nIt was good.",
                "And before that.",
                "----",
                "  kept\n    as  written",
                "First line\nsecond line",
                "a new paragraph"), texts(reading.formatted()));
    }

    @Test
    void whatADesignedMessageHidesOrWouldFetchIsLeftOut() {
        MailReading reading = MailReader.read(message(NEWSLETTER));
        String all = reading.formatted().text();

        assertFalse(all.contains("Hidden"), all);
        assertFalse(all.contains("Only for one mail program"), all);
        assertFalse(all.contains("never run"), all);
        assertFalse(all.contains("Not shown"), all);
        assertFalse(all.contains("interactive form"), all);
        // The logo, the spacer and the linked picture are on a server; the picture of one pixel is tracking.
        List<Picture> remote = reading.pictures(Picture.Source.REMOTE);
        assertEquals(List.of("https://example.org/logo.png", "https://example.org/spacer.gif",
                "https://example.org/b.png"), remote.stream().map(Picture::address).toList());
        assertEquals(120, remote.get(0).width());
        assertEquals(0, remote.get(0).height());
        assertEquals(1, reading.pictures(Picture.Source.TRACKING).size());
        assertEquals("it is declared 1 by 1", reading.pictures(Picture.Source.TRACKING).getFirst().why());
        // A tracking picture's address is not kept: nothing may ask for it.
        assertEquals("", reading.pictures(Picture.Source.TRACKING).getFirst().address());
        Run logo = run(reading.formatted(), "Café Example");
        assertTrue(logo.picture());
        assertEquals(remote.get(0).id(), logo.image());
        assertEquals("https://example.org/", logo.link());
        // A picture that is a link keeps its place though the message does not describe it.
        Block last = block(reading.formatted(), "Not a link and ");
        assertTrue(last.runs().getLast().picture());
        assertEquals("https://example.org/a", last.runs().getLast().link());
        assertEquals("", run(reading.formatted(), "Not a link and ").link());
    }

    @Test
    void aDesignedMessageKeepsItsHeadingsListsQuotesAndEmphasis() {
        Body body = MailReader.read(message(NEWSLETTER)).formatted();

        Block heading = block(body, "Winter news");
        assertEquals(Block.Kind.HEADING, heading.kind());
        assertEquals(1, heading.level());
        assertTrue(run(body, "one of them").bold());
        assertTrue(run(body, "new").italic());
        assertTrue(run(body, "cancelled").struck());
        assertEquals("•", block(body, "Opening hours").marker());
        assertEquals(Block.Kind.ITEM, block(body, "The winter menu").kind());
        assertEquals(1, block(body, "The winter menu").indent());
        assertEquals("https://example.org/menu", run(body, "winter menu").link());
        assertEquals("3.", block(body, "Third").marker());
        assertEquals("4.", block(body, "Fourth").marker());
        assertTrue(run(body, "Item").bold());
        assertEquals(1, block(body, "A customer wrote:\nIt was good.").quote());
        assertEquals(2, block(body, "And before that.").quote());
        assertEquals(0, block(body, "First line\nsecond line").quote());
        assertEquals(Block.Kind.PREFORMATTED, block(body, "  kept\n    as  written").kind());
    }

    @Test
    void aLinkWhoseTextNamesAnotherPlaceSaysWhereItGoes() {
        Body body = MailReader.read(message(NEWSLETTER)).formatted();

        Run site = run(body, "www.example.org");
        assertEquals("https://login.example.net/session", site.link());
        assertEquals("login.example.net", site.goesTo());
        Run mail = run(body, "help@example.org");
        assertEquals("mailto:someone@example.com?subject=Hello", mail.link());
        assertEquals("someone@example.com", mail.goesTo());
        assertEquals("", run(body, "winter menu").goesTo());

        assertEquals("", Texts.goesTo("example.org", "https://www.example.org/x"));
        assertEquals("", Texts.goesTo("https://example.org/page", "http://shop.example.org/page?x=1"));
        assertEquals("", Texts.goesTo("Read more", "https://elsewhere.example.net/"));
        assertEquals("example.com.attacker.example", Texts.goesTo("example.com", "https://example.com.attacker.example/"));
        assertEquals("", Texts.link("data:text/html,<p>x</p>"));
        assertEquals("", Texts.link("file:///etc/passwd"));
        assertEquals("https://example.org/a", Texts.link(" https://example.org/a\n"));
    }

    @Test
    void thePlainFormKeepsItsLinesAndShowsALongAddressShort() {
        Body plain = MailReader.read(message(NEWSLETTER)).plain();

        assertEquals(List.of("Winter news", "Three things this month.\nRead more: https://example.org/…"), texts(plain));
        assertEquals("https://example.org/news/2026/12/winter?utm_source=list&utm_medium=email&id="
                + "0123456789abcdef0123456789abcdef", run(plain, "https://example.org/…").link());
    }

    @Test
    void plainTextIsReadWithItsQuotesRulesAndSignature() {
        MailReading reading = MailReader.read(message(
                "From: Dana Example <dana@example.org>",
                "Subject: Re: Tuesday",
                "Content-Type: text/plain; charset=utf-8",
                "",
                "Yes, Tuesday works (see https://example.org/room_(b)).",
                "Bring the plan.",
                "",
                "",
                "",
                "On Monday Lee wrote:",
                "> Is Tuesday good?",
                "> > Or shall we wait.",
                ">> It can wait.",
                "",
                "=====",
                "-- ",
                "Dana Example",
                "Example Works"));

        assertFalse(reading.twoForms());
        assertEquals(reading.formatted(), reading.plain());
        assertEquals(List.of("Yes, Tuesday works (see https://example.org/room_(b)).\nBring the plan.",
                "On Monday Lee wrote:", "Is Tuesday good?", "Or shall we wait.\nIt can wait.", "----",
                "Dana Example\nExample Works"), texts(reading.formatted()));
        assertEquals(1, block(reading.formatted(), "Is Tuesday good?").quote());
        assertEquals(2, block(reading.formatted(), "Or shall we wait.\nIt can wait.").quote());
        assertEquals("https://example.org/room_(b)", run(reading.formatted(), "https://example.org/room_(b)").link());
    }

    @Test
    void flowedTextRunsOnWhereALineEndsInASpace() {
        MailReading reading = MailReader.read(message(
                "Subject: Flowed",
                "Content-Type: text/plain; charset=us-ascii; format=flowed",
                "",
                "A paragraph that the sender's program broke ",
                "into lines of its own choosing, ",
                "to be joined again.",
                "A line that stands alone.",
                "> Quoted and ",
                "> flowed.",
                " >Not a quote."));

        assertEquals(List.of("A paragraph that the sender's program broke into lines of its own choosing, to be "
                        + "joined again.\nA line that stands alone.", "Quoted and flowed.", ">Not a quote."),
                texts(reading.formatted()));
    }

    @Test
    void aBodyInAnotherCharsetAndEncodingIsDecoded() {
        byte[] body = "Gr\u00FC\u00DFe aus K\u00F6ln".getBytes(StandardCharsets.ISO_8859_1);
        MailReading reading = MailReader.read(message(
                "Subject: =?ISO-8859-1?Q?Gr=FC=DFe?=",
                "From: =?ISO-8859-1?Q?J=FCrgen_Beispiel?= <juergen@example.org>, lee@example.org",
                "Content-Type: text/plain; charset=ISO-8859-1",
                "Content-Transfer-Encoding: base64",
                "",
                Base64.getEncoder().encodeToString(body)));

        assertEquals("Gr\u00FC\u00DFe", reading.subject());
        assertEquals(List.of(new Correspondent("J\u00FCrgen Beispiel", "juergen@example.org"),
                new Correspondent("", "lee@example.org")), reading.from());
        assertEquals(List.of("Gr\u00FC\u00DFe aus K\u00F6ln"), texts(reading.formatted()));
    }

    @Test
    void anHtmlPartThatNamesNoCharsetIsReadByItsOwnDeclaration() {
        byte[] page = "<html><head><meta charset=\"windows-1252\"></head><body><p>Caf\u00E9 \u201Cquoted\u201D</p></body></html>"
                .getBytes(java.nio.charset.Charset.forName("windows-1252"));
        MailReading reading = MailReader.read(message(
                "Subject: Page",
                "Content-Type: text/html",
                "Content-Transfer-Encoding: base64",
                "",
                Base64.getEncoder().encodeToString(page)));

        assertEquals(List.of("Caf\u00E9 \u201Cquoted\u201D"), texts(reading.formatted()));
        assertFalse(reading.twoForms());
    }

    @Test
    void attachmentsAreNamedAndMeasuredAndPicturesTheBodyShowsAreNotListed() {
        MailReading reading = MailReader.read(message(
                "Subject: Report",
                "Content-Type: multipart/mixed; boundary=\"mix\"",
                "",
                "--mix",
                "Content-Type: multipart/related; boundary=\"rel\"",
                "",
                "--rel",
                "Content-Type: text/html; charset=utf-8",
                "",
                "<p>The report is attached.</p><p><img src=\"cid:chart@example.org\"></p>",
                "--rel",
                "Content-Type: image/png",
                "Content-ID: <chart@example.org>",
                "Content-Disposition: inline; filename=\"chart.png\"",
                "Content-Transfer-Encoding: base64",
                "",
                Base64.getEncoder().encodeToString(Png.of(300, 100, 0x336699)),
                "--rel--",
                "--mix",
                "Content-Type: application/pdf; name=\"=?UTF-8?Q?Bericht_f=C3=BCr_M=C3=A4rz.pdf?=\"",
                "Content-Disposition: attachment; filename=\"=?UTF-8?Q?Bericht_f=C3=BCr_M=C3=A4rz.pdf?=\"",
                "Content-Transfer-Encoding: base64",
                "",
                Base64.getEncoder().encodeToString(new byte[1234]),
                "--mix",
                "Content-Type: text/calendar; method=REQUEST; charset=utf-8",
                "",
                "BEGIN:VCALENDAR",
                "END:VCALENDAR",
                "--mix",
                "Content-Type: text/plain; charset=utf-8",
                "Content-Disposition: attachment; filename=\"notes.txt\"",
                "",
                "Not shown as the message's text.",
                "--mix--",
                ""));

        assertEquals(List.of("The report is attached.", ""), texts(reading.formatted()));
        Run chart = reading.formatted().blocks().get(1).runs().getFirst();
        assertTrue(chart.picture());
        // The picture the body shows is carried inside the message, so it is given with its bytes.
        Picture carried = reading.pictures().getFirst();
        assertEquals(Picture.Source.INSIDE, carried.source());
        assertEquals(carried.id(), chart.image());
        assertArrayEquals(Png.of(300, 100, 0x336699), carried.bytes());
        assertEquals(1, reading.pictures().size());
        assertEquals(3, reading.attachments().size());
        assertEquals(new Attachment("Bericht f\u00FCr M\u00E4rz.pdf", "application/pdf", 1234), reading.attachments().get(0));
        assertEquals("text/calendar", reading.attachments().get(1).type());
        assertEquals("notes.txt", reading.attachments().get(2).name());
    }

    @Test
    void aSignedMessageIsReadAndItsSignatureListed() {
        MailReading reading = MailReader.read(message(
                "Subject: Signed",
                "Content-Type: multipart/signed; protocol=\"application/pkcs7-signature\"; micalg=sha-256; boundary=\"sig\"",
                "",
                "--sig",
                "Content-Type: multipart/alternative; boundary=\"alt\"",
                "",
                "--alt",
                "Content-Type: text/plain; charset=us-ascii",
                "",
                "Signed words.",
                "--alt",
                "Content-Type: text/html; charset=us-ascii",
                "",
                "<div>Signed <b>words</b>.</div>",
                "--alt--",
                "--sig",
                "Content-Type: application/pkcs7-signature; name=smime.p7s",
                "Content-Disposition: attachment; filename=smime.p7s",
                "Content-Transfer-Encoding: base64",
                "",
                Base64.getEncoder().encodeToString(new byte[90]),
                "--sig--",
                ""));

        assertEquals(List.of("Signed words."), texts(reading.formatted()));
        assertTrue(run(reading.formatted(), "words").bold());
        assertEquals(List.of("Signed words."), texts(reading.plain()));
        assertTrue(reading.twoForms());
        assertEquals(List.of(new Attachment("smime.p7s", "application/pkcs7-signature", 90)), reading.attachments());
    }

    @Test
    void aMessageInsideAMessageIsReadAsQuotedTextUnderItsHeaders() {
        MailReading reading = MailReader.read(message(
                "Subject: Fwd: Invoice",
                "Content-Type: multipart/mixed; boundary=\"mix\"",
                "",
                "--mix",
                "Content-Type: text/plain; charset=utf-8",
                "",
                "Please look at this.",
                "--mix",
                "Content-Type: message/rfc822",
                "Content-Disposition: attachment; filename=\"Invoice.eml\"",
                "",
                "From: Billing Example <billing@example.com>",
                "To: dana@example.org",
                "Subject: Invoice 12",
                "Date: Mon, 21 Dec 2026 08:00:00 +0000",
                "Content-Type: text/html; charset=utf-8",
                "",
                "<p>Your invoice is <a href=\"https://example.com/invoice/12\">here</a>.</p>",
                "--mix--",
                ""));

        assertEquals(List.of("Please look at this.", "----",
                "From: Billing Example <billing@example.com>\nTo: dana@example.org\n"
                        + "Date: Mon, 21 Dec 2026 08:00:00 +0000\nSubject: Invoice 12",
                "Your invoice is here."), texts(reading.formatted()));
        assertEquals(0, reading.formatted().blocks().get(2).quote());
        assertEquals(1, block(reading.formatted(), "Your invoice is here.").quote());
        assertEquals("https://example.com/invoice/12", run(reading.formatted(), "here").link());
        assertEquals(List.of(), reading.attachments());
    }

    @Test
    void aLongBodyIsCutAndSaysSo() {
        String paragraph = "word ".repeat(2_000);
        List<String> lines = new ArrayList<>(List.of("Subject: Long", "Content-Type: text/plain; charset=utf-8", ""));
        for (int i = 0; i < 20; i++) {
            lines.add(paragraph);
            lines.add("");
        }
        MailReading reading = MailReader.read(message(lines.toArray(String[]::new)));

        assertTrue(reading.formatted().truncated());
        assertTrue(reading.formatted().text().length() <= Body.LIMIT + reading.formatted().blocks().size());
        assertFalse(MailReader.read(message(NEWSLETTER)).formatted().truncated());
    }

    @Test
    void htmlNestedBeyondReasonIsReadAsFarAsItGoesAndNothingFails() {
        String deep = "<div>".repeat(20_000) + "deepest" + "</div>".repeat(20_000);
        MailReading reading = MailReader.read(message(
                "Subject: Deep",
                "Content-Type: text/html; charset=utf-8",
                "",
                "<p>Shallow words.</p>" + deep));

        assertEquals("Shallow words.", reading.formatted().blocks().getFirst().text());
    }

    @Test
    void whatIsNotAMessageIsStillAReading() {
        MailReading nothing = MailReader.read(new byte[0]);
        assertEquals("", nothing.subject());
        assertEquals(List.of(), nothing.formatted().blocks());

        MailReading broken = MailReader.read(message(
                "Subject: Broken",
                "Content-Type: multipart/mixed; boundary=\"gone\"",
                "",
                "No part ever begins."));
        assertEquals("Broken", broken.subject());
    }

    private static MailReading page(String... html) {
        List<String> lines = new ArrayList<>(List.of("Subject: Pictures", "Content-Type: text/html; charset=utf-8", ""));
        lines.addAll(List.of(html));
        return MailReader.read(message(lines.toArray(String[]::new)));
    }

    @Test
    void aPictureThatIsThereToReportTheReadingIsToldApartAndNeverNamedForAsking() {
        MailReading reading = page(
                "<p>Hello.</p>",
                "<img src=\"https://mail.example.com/seen?who=0123\" width=\"1\" height=\"1\">",
                "<img src=\"https://mail.example.com/seen2\" style=\"width:1px;height:1px\">",
                "<img src=\"https://mail.example.com/seen3\" width=\"0\" height=\"0\" style=\"display:block\">",
                "<div style=\"display:none\"><img src=\"https://mail.example.com/hidden.gif\" width=\"200\" height=\"50\"></div>",
                "<img src=\"https://example.us5.list-manage.com/track/open.php?u=1&id=2&e=3\" alt=\"\">",
                "<img src=\"https://u123.ct.sendgrid.net/wf/open?upn=abc\" alt=\"\" width=\"100\" height=\"20\">",
                "<img src=\"https://abc.r.us-east-1.awstrack.me/I0/0100/abc/def\" alt=\"\">",
                "<img src=\"https://track.hubspot.example.net/e1t/o/__ptq.gif\" alt=\"\">",
                "<p><img src=\"https://example.org/photo.jpg\" alt=\"The team\" width=\"400\" height=\"300\"></p>");

        List<Picture> tracking = reading.pictures(Picture.Source.TRACKING);
        assertEquals(8, tracking.size(), tracking.toString());
        assertEquals(List.of("it is declared 1 by 1", "it is declared 1 by 1", "it is declared 0 by 0", "it is hidden",
                "its address counts the opening of a message", "its address counts the opening of a message",
                "its address counts the opening of a message", "its address counts the opening of a message"),
                tracking.stream().map(Picture::why).toList());
        for (Picture one : tracking) {
            assertEquals("", one.address());
        }
        // The one picture worth asking for is named, with the size the message declares for it.
        List<Picture> remote = reading.pictures(Picture.Source.REMOTE);
        assertEquals(1, remote.size());
        assertEquals("https://example.org/photo.jpg", remote.getFirst().address());
        assertEquals(400, remote.getFirst().width());
        assertEquals(300, remote.getFirst().height());
        // No tracking picture has a place in the text.
        assertEquals(List.of("Hello.", "The team"), texts(reading.formatted()));
    }

    @Test
    void aPictureThatCannotBeAskedForSafelyIsRefused() {
        MailReading reading = page(
                "<p><img src=\"http://example.org/plain.png\" alt=\"Not encrypted\"></p>",
                "<p><img src=\"file:///Users/someone/picture.png\" alt=\"A file\"></p>",
                "<p><img src=\"//example.org/no-scheme.png\"></p>",
                "<p><img src=\"cid:nowhere@example.org\" alt=\"Not carried\"></p>",
                "<p><img src=\"data:image/svg+xml;base64,PHN2Zy8+\" alt=\"A drawing\"></p>");

        assertEquals(List.of(), reading.pictures(Picture.Source.REMOTE));
        assertEquals(List.of(), reading.pictures(Picture.Source.INSIDE));
        assertEquals(List.of("its address is not an encrypted one", "its address is not a web address",
                "its address is not a web address", "the message does not carry it",
                "it is not a picture that can be shown"),
                reading.pictures(Picture.Source.REFUSED).stream().map(Picture::why).toList());
        // A described picture keeps its description, so the reader knows something was there.
        assertEquals(List.of("Not encrypted", "A file", "Not carried", "A drawing"), texts(reading.formatted()));
    }

    @Test
    void aPictureWrittenIntoThePageItselfIsGivenWithItsBytes() {
        byte[] dot = Png.of(24, 24, 0xCC0000);
        MailReading reading = page("<p>Status: <img src=\"data:image/png;base64,"
                + Base64.getEncoder().encodeToString(dot) + "\" alt=\"red\" width=\"12\" height=\"12\"> late</p>");

        Picture carried = reading.pictures(Picture.Source.INSIDE).getFirst();
        assertArrayEquals(dot, carried.bytes());
        assertEquals(12, carried.width());
        assertEquals(carried.id(), run(reading.formatted(), "red").image());
    }

    @Test
    void picturesAreNamedOnceAcrossAMessageThatHasAMessageInside() {
        MailReading reading = MailReader.read(message(
                "Subject: Forwarded",
                "Content-Type: multipart/mixed; boundary=\"mix\"",
                "",
                "--mix",
                "Content-Type: text/html; charset=utf-8",
                "",
                "<p><img src=\"https://example.org/one.png\" alt=\"One\"></p>",
                "--mix",
                "Content-Type: message/rfc822",
                "",
                "Subject: Inside",
                "Content-Type: text/html; charset=utf-8",
                "",
                "<p><img src=\"https://example.org/two.png\" alt=\"Two\"></p>",
                "--mix--",
                ""));

        List<Picture> remote = reading.pictures(Picture.Source.REMOTE);
        assertEquals(List.of("p1", "p2"), remote.stream().map(Picture::id).toList());
        assertEquals("p1", run(reading.formatted(), "One").image());
        assertEquals("p2", run(reading.formatted(), "Two").image());
    }
}
