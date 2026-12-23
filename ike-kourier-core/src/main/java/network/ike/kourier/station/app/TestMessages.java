package network.ike.kourier.station.app;

import java.util.ArrayList;
import java.util.List;

/**
 * The bodies of the standard test agents' invented messages.
 *
 * <p>Most are one line of plain text. Two are written as mail of their sort is: the information
 * agent's message is a mailing list's, designed in HTML with a plain form beside it, and the junk
 * agent's is designed to mislead, with a picture for a button, a link whose text names one site
 * while it goes to another, and a tracking picture. They give a person something to read in the
 * curator's view that looks like mail, and they come from no mail store: every name and address
 * is invented, under {@code example.org}, {@code example.com} and {@code example.net}.
 */
final class TestMessages {

    private static final String LINE = "An invented message, written by the kourier station to try itself out.";

    private static final String MINUTES_PLAIN = """
            Minutes of Tuesday's meeting

            Present: Dana, Lee and Sam. This is an invented message, written by the kourier station to try itself out.

            Decisions
            1. The budget is accepted as proposed.
            2. The March meeting moves to the 18th.

            Actions
            Budget letter - Dana - 12 January
            Room for March - Sam - 5 January

            The papers are in the shared folder:
            https://minutes.example.org/meetings/2026/12/22/papers?list=minutes&message=0123456789abcdef0123456789abcdef

            Lee wrote on Monday:
            > Please read the budget before we meet.

            --\s
            You receive this because you are on the Minutes list.
            """;

    /*
     * The one picture on a server is at a name that never resolves (RFC 6761), so loading the
     * pictures of this invented message can reach no server: it shows what a picture that cannot
     * be had looks like.
     */
    private static final String MINUTES_DESIGNED = """
            <!doctype html>
            <html><head><meta charset="utf-8"><title>Minutes</title>
            <style>.preview{display:none} @media (max-width:600px){.wide{display:none}}</style></head>
            <body style="margin:0">
            <span class="preview">Budget accepted, March meeting moved.</span>
            <table width="100%" cellpadding="0" cellspacing="0"><tr><td align="center">
            <table width="600" cellpadding="0" cellspacing="0"><tr><td>
            <a href="https://minutes.example.org/"><img src="cid:logo@minutes.example.org" alt="Example Works" width="140" height="40"></a>
            <h1 class="wide">Minutes of Tuesday's meeting</h1>
            <p>Present: <b>Dana</b>, <b>Lee</b> and <b>Sam</b>. This is an <em>invented</em> message,
            written by the kourier station to try itself out.</p>
            <h2>Decisions</h2>
            <ol><li>The budget is accepted as proposed.</li><li>The March meeting moves to the 18th.</li></ol>
            <h2>Actions</h2>
            <table cellpadding="4"><tr><th>What</th><th>Who</th><th>By</th></tr>
            <tr><td>Budget letter</td><td>Dana</td><td>12 January</td></tr>
            <tr><td>Room for March</td><td>Sam</td><td>5 January</td></tr></table>
            <p><img src="https://minutes.example.invalid/attendance.png" alt="Attendance this year" width="320" height="120"></p>
            <p>The papers are in <a href="https://minutes.example.org/meetings/2026/12/22/papers?list=minutes&amp;message=0123456789abcdef0123456789abcdef">the shared folder</a>.</p>
            <p>Lee wrote on Monday:</p>
            <blockquote>Please read the budget before we meet.</blockquote>
            <hr>
            <p style="font-size:12px;color:#777">You receive this because you are on the Minutes list.
            <a href="https://minutes.example.org/leave">Leave the list</a></p>
            <img src="https://minutes.example.org/open.gif?message=0123456789abcdef" width="1" height="1" alt="">
            </td></tr></table>
            </td></tr></table>
            </body></html>
            """;

    private static final String PRIZE_PLAIN = """
            CONGRATULATIONS!

            Your address was drawn. Claim your prize at www.example.com within 24 hours:
            https://prizes.example.net/claim?winner=0123456789abcdef0123456789abcdef0123456789abcdef

            This is an invented message, written by the kourier station to try itself out.
            """;

    private static final String PRIZE_DESIGNED = """
            <html><body>
            <div style="display:none;max-height:0;overflow:hidden">You have been selected&zwnj;&nbsp;&zwnj;&nbsp;</div>
            <center>
            <h1>CONGRATULATIONS!</h1>
            <p>Your address was drawn. Claim your prize at
            <a href="https://prizes.example.net/claim?winner=0123456789abcdef0123456789abcdef0123456789abcdef">www.example.com</a>
            within <b>24 hours</b>.</p>
            <p><a href="https://prizes.example.net/claim?winner=0123456789abcdef0123456789abcdef0123456789abcdef"><img
            src="https://prizes.example.net/button.png" width="240" height="60"></a></p>
            <p>Questions? Write to <a href="mailto:claims@prizes.example.net">help@example.com</a>.</p>
            <p><small>This is an invented message, written by the kourier station to try itself out.</small></p>
            </center>
            <img src="https://prizes.example.net/seen.gif?winner=0123456789abcdef" width="1" height="1">
            <script>window.location = "https://prizes.example.net/";</script>
            </body></html>
            """;

    /** A small invented logo, 280 by 80 pixels, as a PNG file in base64. */
    private static final List<String> LOGO = List.of(
            "iVBORw0KGgoAAAANSUhEUgAAARgAAABQCAIAAABNkP1uAAABLElEQVR42u3csQ3EIBBFwe2E0lyQ",
            "26E0ckgdOLNAZpmvV8DpTpPA2VGuW9LHwlcggSSBJIEkCSQJJAkkCSRJIEkgSSBJID3qP5ufUCCB",
            "JJBAkkCSQAJJIIEkkECSQJJAAkkggSSQckLqlnoggWSnQpr9QUEykEAykEAykEACCSSHDQ4bDCSQ",
            "DCSQDCSQQDKQQDKQQDKQ/GlVAknaHdKOF7ISSCAJJJAEEkiSwwYJJJAEEkgCCSQJpLdaDS0IJJAE",
            "EkgggQQSSCC5kF33aANIIIEEEkgggSSQQAIJJIcNLmQFEkgCCSQJJAkkkAQSSAIpJyQvTBRIIIEE",
            "EkgggQQSSAJJAgkkgQSSQAJJAkkCCSRlgyQJJAkkCSQJJEkgSSBJIEkgSQJJAkkCSTqsAQ3B2LLS",
            "vL0DAAAAAElFTkSuQmCC");

    private TestMessages() {
    }

    /**
     * The body of a test agent's message, as the lines that follow the MIME-Version header: the
     * Content-Type header, an empty line, and the content.
     *
     * @param agent the agent
     * @return the lines
     */
    static List<String> entity(TestAgent agent) {
        return switch (agent) {
            case INFORMATION -> twoForms(MINUTES_PLAIN, MINUTES_DESIGNED, true);
            case JUNK -> twoForms(PRIZE_PLAIN, PRIZE_DESIGNED, false);
            default -> List.of("Content-Type: text/plain; charset=utf-8", "", LINE, "");
        };
    }

    /**
     * A message in two forms. With a logo, the designed form is a page and the picture it shows,
     * carried together inside the message.
     */
    static List<String> twoForms(String plain, String designed, boolean logo) {
        List<String> lines = new ArrayList<>(List.of(
                "Content-Type: multipart/alternative; boundary=\"kourier-test-forms\"",
                "",
                "--kourier-test-forms",
                "Content-Type: text/plain; charset=utf-8",
                "",
                plain.strip().replace("\n", "\r\n"),
                "",
                "--kourier-test-forms"));
        if (logo) {
            lines.addAll(List.of(
                    "Content-Type: multipart/related; boundary=\"kourier-test-page\"",
                    "",
                    "--kourier-test-page"));
        }
        lines.addAll(List.of(
                "Content-Type: text/html; charset=utf-8",
                "",
                designed.strip().replace("\n", "\r\n"),
                ""));
        if (logo) {
            lines.addAll(List.of(
                    "--kourier-test-page",
                    "Content-Type: image/png",
                    "Content-Transfer-Encoding: base64",
                    "Content-ID: <logo@minutes.example.org>",
                    "Content-Disposition: inline; filename=\"logo.png\"",
                    ""));
            lines.addAll(LOGO);
            lines.addAll(List.of("", "--kourier-test-page--", ""));
        }
        lines.addAll(List.of("--kourier-test-forms--", ""));
        return List.copyOf(lines);
    }
}
