package network.ike.kourier.curator.view;

import network.ike.kourier.station.app.TestAgent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The lines a person reads, from what a real station answers about invented messages. */
class MessageLinesTest {

    private static final ZoneId ZONE = ZoneId.of("America/Los_Angeles");

    @TempDir
    Path folder;

    private static List<String> texts(List<MessageLines.Line> lines) {
        return lines.stream().map(line -> line.kind() == MessageLines.Kind.RULE ? "----" : line.text()).toList();
    }

    private static MessageLines.Piece piece(List<MessageLines.Line> lines, String text) {
        return lines.stream().flatMap(line -> line.pieces().stream()).filter(one -> one.text().strip().equals(text.strip()))
                .findFirst().orElseThrow(() -> new AssertionError("No piece \"" + text + "\" in " + texts(lines)));
    }

    @Test
    void aDesignedMessageIsItsHeadersThenItsWordsInOrder() throws Exception {
        Desk desk = new TestStation(folder).waiting(TestAgent.INFORMATION);
        Desk.Waiting kourier = TestStation.of(desk, TestAgent.INFORMATION);
        List<MessageLines.Line> lines = MessageLines.of(kourier, MessageLines.Form.FORMATTED, ZONE);
        List<String> texts = texts(lines);

        assertEquals("FYI: minutes of Tuesday's meeting", texts.get(0));
        assertEquals(MessageLines.Kind.SUBJECT, lines.get(0).kind());
        assertEquals("From  Lee Example <lee@example.org>", texts.get(1));
        assertEquals("To  Owner Example <owner@example.net>", texts.get(2));
        assertTrue(texts.get(3).startsWith("Sent  "), texts.get(3));
        assertTrue(texts.get(3).contains(", received "), texts.get(3));
        assertEquals("Mailing list  minutes.example.org", texts.get(4));
        assertEquals("Kourier  round 1, 3 commits", texts.get(5));
        assertEquals(List.of(
                "----",
                "1 picture is not loaded. 1 tracking picture was blocked.",
                "[Picture: Example Works]",
                "Minutes of Tuesday's meeting",
                "Present: Dana, Lee and Sam. This is an invented message, written by the kourier station to try itself out.",
                "Decisions",
                "1. The budget is accepted as proposed.",
                "2. The March meeting moves to the 18th.",
                "Actions",
                "What  ·  Who  ·  By",
                "Budget letter  ·  Dana  ·  12 January",
                "Room for March  ·  Sam  ·  5 January",
                "[Picture: Attendance this year]",
                "The papers are in the shared folder.",
                "Lee wrote on Monday:",
                "Please read the budget before we meet.",
                "----",
                "You receive this because you are on the Minutes list. Leave the list"), texts.subList(6, texts.size()));

        MessageLines.Line heading = lines.get(9);
        assertEquals(MessageLines.Kind.HEADING, heading.kind());
        assertEquals(1, heading.level());
        assertTrue(piece(lines, "Dana").bold());
        assertTrue(piece(lines, "invented").italic());
        assertTrue(piece(lines, "[Picture: Example Works]").muted());
        assertEquals("https://minutes.example.org/", piece(lines, "[Picture: Example Works]").link());
        assertTrue(piece(lines, "the shared folder").link().startsWith("https://minutes.example.org/meetings/"));
        assertEquals(1, lines.get(texts.indexOf("Please read the budget before we meet.")).quote());
        assertEquals(1, lines.get(texts.indexOf("1. The budget is accepted as proposed.")).indent());
        assertFalse(String.join("\n", texts).contains("Budget accepted, March meeting moved."), "the hidden preview");
    }

    @Test
    void thePlainFormIsOfferedBesideTheDesignedOne() throws Exception {
        Desk desk = new TestStation(folder).waiting(TestAgent.INFORMATION);
        Desk.Waiting kourier = TestStation.of(desk, TestAgent.INFORMATION);
        assertTrue(kourier.message().orElseThrow().plain().isPresent());
        List<String> texts = texts(MessageLines.of(kourier, MessageLines.Form.PLAIN, ZONE));

        assertTrue(texts.contains("Budget letter - Dana - 12 January"), texts.toString());
        assertTrue(texts.contains("https://minutes.example.org/…"), texts.toString());
        assertTrue(texts.contains("Please read the budget before we meet."), texts.toString());
        assertFalse(String.join("\n", texts).contains("picture"), texts.toString());
        // The signature's separator is a rule, as the rule above the body is.
        assertEquals(2, texts.stream().filter("----"::equals).count());
    }

    @Test
    void aMessageMadeToMisleadShowsWhereItsLinksGo() throws Exception {
        Desk desk = new TestStation(folder).waiting(TestAgent.JUNK);
        Desk.Waiting kourier = TestStation.of(desk, TestAgent.JUNK);
        List<MessageLines.Line> lines = MessageLines.of(kourier, MessageLines.Form.FORMATTED, ZONE);
        List<String> texts = texts(lines);

        assertTrue(texts.contains("Your address was drawn. Claim your prize at www.example.com (goes to "
                + "prizes.example.net) within 24 hours."), texts.toString());
        assertTrue(texts.contains("Questions? Write to help@example.com (goes to claims@prizes.example.net)."),
                texts.toString());
        // The button is a picture the message does not describe; it keeps its place because it is a link.
        assertTrue(piece(lines, "[Picture]").link().startsWith("https://prizes.example.net/claim?"));
        assertTrue(texts.contains("1 picture is not loaded. 1 tracking picture was blocked."), texts.toString());
        String all = String.join("\n", texts);
        assertFalse(all.contains("You have been selected"), all);
        assertFalse(all.contains("window.location"), all);
        assertTrue(piece(lines, " (goes to prizes.example.net)").muted());
        assertEquals("", piece(lines, " (goes to prizes.example.net)").link());
    }

    @Test
    void aMessageOfOneFormOffersNoOther() throws Exception {
        Desk desk = new TestStation(folder).waiting(TestAgent.APPROVAL);
        Desk.Waiting kourier = TestStation.of(desk, TestAgent.APPROVAL);
        assertEquals(Optional.empty(), kourier.message().orElseThrow().plain());
        List<String> texts = texts(MessageLines.of(kourier, MessageLines.Form.PLAIN, ZONE));

        assertEquals("An invented message, written by the kourier station to try itself out.", texts.getLast());
        assertEquals("----", texts.get(texts.size() - 2));
    }

    @Test
    void aStationWithOlderSoftwareIsStillRead() {
        Desk.Waiting kourier = new Desk.Waiting("k", "Hello", "Dana Example <dana@example.org>",
                Instant.parse("2026-12-23T18:00:00Z"), "Subject: Hello\nFrom: Dana\n\nFirst line\nsecond line\n\nNext.",
                true, Optional.empty(), 2, 1, List.of());

        assertEquals(List.of("Hello", "From  Dana Example <dana@example.org>", "Received  Wed 23 Dec 2026 10:00",
                "Kourier  round 2, 1 commit", "----",
                "This station runs older software, so the message is shown as plain text.", "Subject: Hello",
                "From: Dana", "First line", "second line", "Next.", "The text was cut short."),
                texts(MessageLines.of(kourier, MessageLines.Form.FORMATTED, ZONE)));
    }

    @Test
    void attachmentsAndSizesAreWrittenOut() {
        Message message = new Message("", List.of(new Message.Correspondent("Dana", "dana@example.org")), List.of(),
                List.of(new Message.Correspondent("", "lee@example.org")),
                List.of(new Message.Correspondent("", "DANA@example.org")), Optional.empty(), "",
                new Message.Body(List.of(), true), Optional.empty(),
                List.of(new Message.Attachment("plan.pdf", "application/pdf", 4_210),
                        new Message.Attachment("", "application/pkcs7-signature", 1_496),
                        new Message.Attachment("", "text/calendar", 12_400_000)), List.of(), 0);
        Desk.Waiting kourier = new Desk.Waiting("k", "From the station", "x", Instant.parse("2026-12-23T18:00:00Z"), "",
                false, Optional.of(message), 1, 3, List.of());

        assertEquals(List.of("From the station", "From  Dana <dana@example.org>", "Cc  lee@example.org",
                "Received  Wed 23 Dec 2026 10:00",
                "Attached, not opened here  plan.pdf (4.2 KB), a digital signature (1.5 KB), a calendar invitation "
                        + "(12 MB)", "Kourier  round 1, 3 commits", "----", "The message has no text.",
                "The text was cut short."), texts(MessageLines.of(kourier, MessageLines.Form.FORMATTED, ZONE)));
        assertEquals("1 byte", MessageLines.size(1));
        assertEquals("999 bytes", MessageLines.size(999));
    }

    @Test
    void aPictureTheStationGivesStandsInItsLineAndTheOthersAreAccountedFor() throws Exception {
        Fx.start();
        TestStation station = new TestStation(folder);
        Desk.Waiting kourier = TestStation.of(station.waiting(TestAgent.INFORMATION), TestAgent.INFORMATION);
        Pictures pictures = Pictures.parse(station.pictures(kourier));

        List<MessageLines.Line> lines = MessageLines.of(kourier, MessageLines.Form.FORMATTED, ZONE, pictures);
        List<String> texts = texts(lines);

        // The logo is carried inside the message, so it is shown; in the text it counts as one space.
        assertTrue(pictures.shows("p1"));
        assertFalse(texts.contains("[Picture: Example Works]"), texts.toString());
        MessageLines.Piece logo = lines.get(8).pieces().getFirst();
        assertEquals(new MessageLines.Piece(" ", false, false, false, false, false, "https://minutes.example.org/",
                "p1", "Example Works"), logo);
        // The chart is on a server and was not asked for, and the picture of one pixel never is.
        assertEquals("1 picture is not loaded. 1 tracking picture was blocked.", texts.get(7));
        assertTrue(texts.contains("[Picture: Attendance this year]"), texts.toString());
        assertTrue(pictures.notLoaded());
        // The plain form has no pictures and says nothing of them.
        assertFalse(String.join("\n", texts(MessageLines.of(kourier, MessageLines.Form.PLAIN, ZONE, pictures)))
                .contains("picture"));
    }

    private static Message.Run picture(String text, String link, String image) {
        return new Message.Run(text, false, false, false, false, true, link, "", image);
    }

    private static Desk.Waiting withPictures() {
        Message.Block first = new Message.Block("paragraph", 0, "", 0, 0, List.of(picture("", "", "p1")));
        Message.Block second = new Message.Block("paragraph", 0, "", 0, 0, List.of(
                new Message.Run("Seen: ", false, false, false, false, false, "", "", ""),
                picture("A chart", "", "p2"), picture("", "https://example.org/", "p3"), picture("Counted", "", "p4")));
        Message message = new Message("Pictures", List.of(new Message.Correspondent("Lee", "lee@example.org")),
                List.of(), List.of(), List.of(), Optional.empty(), "", new Message.Body(List.of(first, second), false),
                Optional.empty(), List.of(), List.of(new Message.Slot("p1", true, 600, 20),
                new Message.Slot("p2", true, 0, 0), new Message.Slot("p3", true, 0, 0),
                new Message.Slot("p4", true, 0, 0)), 2);
        return new Desk.Waiting("k", "Pictures", "Lee <lee@example.org>", Instant.parse("2026-12-23T18:00:00Z"), "",
                false, Optional.of(message), 1, 3, List.of());
    }

    @Test
    void aPictureThatIsNotShownIsWordsOrNothingAndTheNoteSaysWhy() {
        Desk.Waiting kourier = withPictures();

        // Before the station answers: a picture that says nothing and leads nowhere has no words, and no line.
        assertEquals(List.of("4 pictures are not loaded. 2 tracking pictures were blocked.",
                "Seen: [Picture: A chart][Picture][Picture: Counted]"),
                texts(MessageLines.of(kourier, MessageLines.Form.FORMATTED, ZONE)).subList(5, 7));

        // The owner named the sender as safe, but the mail service did not prove the message is theirs.
        Pictures unproven = new Pictures(true, "lee@example.org", false, true, "not-loaded", 2, Map.of(), Set.of(), 0);
        assertEquals("4 pictures are not loaded. The sender is on the safe senders list, but the mail service did not"
                + " prove that this message is from that sender. 2 tracking pictures were blocked.",
                texts(MessageLines.of(kourier, MessageLines.Form.FORMATTED, ZONE, unproven)).get(5));

        // The station asked: one picture turned out to be tracking, and the others could not be had.
        Pictures asked = new Pictures(true, "lee@example.org", true, true, "loaded", 3, Map.of(), Set.of("p4"), 3);
        assertEquals(List.of("3 pictures could not be loaded. 3 tracking pictures were blocked.",
                "Seen: [Picture: A chart][Picture]"),
                texts(MessageLines.of(kourier, MessageLines.Form.FORMATTED, ZONE, asked)).subList(5, 7));
    }
}
