package network.ike.kourier.curator.view;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * A waiting kourier's message as the lines the view draws: the subject, a line for each header a
 * person decides by, what is attached, and the body's blocks, each line of a block a line here.
 *
 * <p>This is where the words a person reads are chosen, and nothing here draws: a picture becomes
 * the words {@code [Picture: …]}, a link whose text names another place gets where it goes after
 * it, sizes and times are written out.
 */
final class MessageLines {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEE d MMM yyyy HH:mm", Locale.ENGLISH);

    private MessageLines() {
    }

    /** Which form of the body is shown. */
    enum Form {
        /** The body as the sender designed it. */
        FORMATTED,
        /** The body as plain text. */
        PLAIN
    }

    /** What a line is, which decides how it is drawn. */
    enum Kind {
        /** The subject. */
        SUBJECT,
        /** A header: a label and its value. */
        HEADER,
        /** A remark of the view's own about the message. */
        NOTE,
        /** A heading of the body. */
        HEADING,
        /** Body text. */
        TEXT,
        /** An item of a list, with its bullet or number first. */
        ITEM,
        /** Body text set in a fixed-width face. */
        PREFORMATTED,
        /** A line across. */
        RULE
    }

    /**
     * A stretch of a line drawn one way.
     *
     * @param text   the text
     * @param bold   bold
     * @param italic italic
     * @param code   fixed-width
     * @param struck struck through
     * @param muted  drawn quieter than the text around it: a label, a picture's place, a remark
     * @param link   the address it links to, or empty
     * @param image     for a picture that is shown, its name; the text is then one space, which is what
     *                  the picture counts as in the line
     * @param described for a picture that is shown, the message's description of it
     */
    record Piece(String text, boolean bold, boolean italic, boolean code, boolean struck, boolean muted, String link,
                 String image, String described) {

        static Piece of(String text) {
            return new Piece(text, false, false, false, false, false, "", "", "");
        }

        static Piece muted(String text) {
            return new Piece(text, false, false, false, false, true, "", "", "");
        }
    }

    /**
     * One line.
     *
     * @param kind   what it is
     * @param level  a heading's level, otherwise 0
     * @param quote  how deep it is in quoted text
     * @param indent how deep it is in lists
     * @param first  whether it is the first line of its block
     * @param last   whether it is the last line of its block
     * @param pieces its text
     */
    record Line(Kind kind, int level, int quote, int indent, boolean first, boolean last, List<Piece> pieces) {

        Line {
            pieces = List.copyOf(pieces);
        }

        /** The line's text with nothing of how it is drawn. */
        String text() {
            return pieces.stream().map(Piece::text).collect(Collectors.joining());
        }
    }

    /**
     * The lines of a waiting kourier's message.
     *
     * @param kourier the kourier
     * @param form    the form of the body to show; the designed one is shown when the message has
     *                no separate plain form
     * @param zone    the time zone times are written in
     * @return the lines
     */
    static List<Line> of(Desk.Waiting kourier, Form form, ZoneId zone) {
        return of(kourier, form, zone, Pictures.NONE);
    }

    /**
     * The lines of a waiting message, with the pictures its station gave.
     *
     * @param kourier  the waiting kourier
     * @param form     the form to show
     * @param zone     the time zone the times are shown in
     * @param pictures the message's pictures, or {@link Pictures#NONE} when its station has not answered
     * @return the lines
     */
    static List<Line> of(Desk.Waiting kourier, Form form, ZoneId zone, Pictures pictures) {
        List<Line> lines = new ArrayList<>();
        Message message = kourier.message().orElse(null);
        String subject = message != null && !message.subject().isBlank() ? message.subject() : kourier.subject();
        lines.add(new Line(Kind.SUBJECT, 0, 0, 0, true, true,
                List.of(Piece.of(subject.isBlank() ? "(no subject)" : subject))));
        if (message == null) {
            header(lines, "From", kourier.sender());
            header(lines, "Received", when(kourier.received(), zone));
            kourierLine(lines, kourier);
            lines.add(rule());
            note(lines, "This station runs older software, so the message is shown as plain text.");
            plain(lines, kourier.text());
            cut(lines, kourier.truncated());
            return lines;
        }
        header(lines, "From", message.from().isEmpty() ? kourier.sender() : shown(message.from()));
        header(lines, "To", shown(message.to()));
        header(lines, "Cc", shown(message.cc()));
        if (!addresses(message.replyTo()).equals(addresses(message.from()))) {
            header(lines, "Reply to", shown(message.replyTo()));
        }
        header(lines, message.sent().isPresent() ? "Sent" : "Received", message.sent().isPresent()
                ? when(message.sent().get(), zone) + ", received " + when(kourier.received(), zone)
                : when(kourier.received(), zone));
        header(lines, "Mailing list", message.mailingList());
        header(lines, "Attached, not opened here", message.attachments().stream().map(MessageLines::shown)
                .collect(Collectors.joining(", ")));
        kourierLine(lines, kourier);
        lines.add(rule());
        boolean plain = form == Form.PLAIN && message.plain().isPresent();
        Message.Body body = plain ? message.plain().get() : message.formatted();
        if (!plain) {
            pictureNote(lines, message, pictures);
        }
        if (body.blocks().isEmpty()) {
            note(lines, "The message has no text.");
        }
        for (Message.Block block : body.blocks()) {
            block(lines, block, pictures);
        }
        cut(lines, body.truncated());
        return lines;
    }

    /**
     * The lines of a remark shown in place of a message, such as why a station could not be read.
     *
     * @param text the remark
     * @return the lines
     */
    static List<Line> remark(String text) {
        List<Line> lines = new ArrayList<>();
        plain(lines, text);
        return lines;
    }

    private static void header(List<Line> lines, String label, String value) {
        if (!value.isBlank()) {
            lines.add(new Line(Kind.HEADER, 0, 0, 0, true, true, List.of(Piece.muted(label + "  "), Piece.of(value))));
        }
    }

    private static void kourierLine(List<Line> lines, Desk.Waiting kourier) {
        header(lines, "Kourier", "round " + kourier.round() + ", " + kourier.commits()
                + (kourier.commits() == 1 ? " commit" : " commits"));
    }

    private static void note(List<Line> lines, String text) {
        lines.add(new Line(Kind.NOTE, 0, 0, 0, true, true, List.of(Piece.muted(text))));
    }

    private static void cut(List<Line> lines, boolean truncated) {
        if (truncated) {
            note(lines, "The text was cut short.");
        }
    }

    private static Line rule() {
        return new Line(Kind.RULE, 0, 0, 0, true, true, List.of());
    }

    /** Plain text as lines: a blank line ends a block. */
    private static void plain(List<Line> lines, String text) {
        List<String> block = new ArrayList<>();
        for (String line : (text + "\n\n").replace("\r\n", "\n").split("\n", -1)) {
            if (!line.isBlank()) {
                block.add(line.stripTrailing());
                continue;
            }
            for (int i = 0; i < block.size(); i++) {
                lines.add(new Line(Kind.TEXT, 0, 0, 0, i == 0, i == block.size() - 1, List.of(Piece.of(block.get(i)))));
            }
            block.clear();
        }
    }

    /**
     * Says, in one line, what became of the pictures that are not shown: those on a server that were
     * not asked for, those that could not be had, and those that were there to report the reading.
     */
    private static void pictureNote(List<Line> lines, Message message, Pictures pictures) {
        long remote = message.pictures().stream().filter(Message.Slot::remote).count();
        List<String> said = new ArrayList<>();
        if (remote > 0 && (!pictures.answered() || pictures.notLoaded())) {
            said.add(remote == 1 ? "1 picture is not loaded." : remote + " pictures are not loaded.");
            if (pictures.safe() && !pictures.proven()) {
                said.add("The sender is on the safe senders list, but the mail service did not prove that this"
                        + " message is from that sender.");
            }
        }
        if (pictures.failed() > 0) {
            said.add(pictures.failed() == 1 ? "1 picture could not be loaded."
                    : pictures.failed() + " pictures could not be loaded.");
        }
        int trackers = pictures.answered() ? pictures.trackers() : message.trackers();
        if (trackers > 0) {
            said.add(trackers == 1 ? "1 tracking picture was blocked." : trackers + " tracking pictures were blocked.");
        }
        if (!said.isEmpty()) {
            note(lines, String.join(" ", said));
        }
    }

    private static void block(List<Line> lines, Message.Block block, Pictures pictures) {
        if (block.kind().equals("rule")) {
            lines.add(new Line(Kind.RULE, 0, block.quote(), block.indent(), true, true, List.of()));
            return;
        }
        Kind kind = switch (block.kind()) {
            case "heading" -> Kind.HEADING;
            case "preformatted" -> Kind.PREFORMATTED;
            case "item" -> Kind.ITEM;
            default -> Kind.TEXT;
        };
        List<List<Piece>> split = new ArrayList<>();
        List<Piece> line = new ArrayList<>();
        // Whether a picture that is not shown, and has no words to stand for it, was on the line.
        boolean left = false;
        if (!block.marker().isEmpty()) {
            line.add(Piece.of(block.marker() + " "));
        }
        List<Message.Run> runs = block.runs();
        for (int i = 0; i < runs.size(); i++) {
            Message.Run run = runs.get(i);
            boolean drawn = true;
            if (run.picture()) {
                if (pictures.shows(run.image())) {
                    line.add(new Piece(" ", false, false, false, false, false, run.link(), run.image(), run.text()));
                } else if (pictures.tracking().contains(run.image())
                        || (run.text().isBlank() && run.link().isEmpty())) {
                    // A tracking picture, and one that says nothing and leads nowhere, has no words to stand for it.
                    left = true;
                    drawn = false;
                } else {
                    line.add(new Piece(run.text().isBlank() ? "[Picture]" : "[Picture: " + run.text() + "]", false,
                            false, false, false, true, run.link(), "", ""));
                }
            } else {
                String[] parts = run.text().split("\n", -1);
                for (int part = 0; part < parts.length; part++) {
                    if (part > 0) {
                        left = add(split, line, left);
                        line = new ArrayList<>();
                    }
                    if (!parts[part].isEmpty()) {
                        line.add(new Piece(parts[part], run.bold(), run.italic(), run.code(), run.struck(), false,
                                run.link(), "", ""));
                    }
                }
            }
            boolean linkEnds = i == runs.size() - 1 || !runs.get(i + 1).link().equals(run.link());
            if (!run.goesTo().isEmpty() && linkEnds && drawn) {
                line.add(Piece.muted(" (goes to " + run.goesTo() + ")"));
            }
        }
        add(split, line, left);
        for (int i = 0; i < split.size(); i++) {
            lines.add(new Line(kind, block.level(), block.quote(), block.indent(), i == 0, i == split.size() - 1,
                    split.get(i)));
        }
    }

    /**
     * Ends a line of a block. A line that is empty because its picture is not shown is no line.
     *
     * @return false: the next line starts with no picture left out
     */
    private static boolean add(List<List<Piece>> split, List<Piece> line, boolean left) {
        boolean empty = line.stream().allMatch(piece -> piece.text().isBlank() && piece.image().isEmpty());
        if (!(left && empty)) {
            split.add(line);
        }
        return false;
    }

    private static String shown(List<Message.Correspondent> correspondents) {
        return correspondents.stream().map(Message.Correspondent::shown).collect(Collectors.joining(", "));
    }

    private static List<String> addresses(List<Message.Correspondent> correspondents) {
        return correspondents.stream().map(one -> one.address().toLowerCase(Locale.ROOT)).sorted().toList();
    }

    private static String shown(Message.Attachment attachment) {
        String what = !attachment.name().isBlank() ? attachment.name() : switch (attachment.type()) {
            case "application/pkcs7-signature", "application/x-pkcs7-signature", "application/pgp-signature" ->
                    "a digital signature";
            case "text/calendar" -> "a calendar invitation";
            case "message/rfc822" -> "a message";
            default -> attachment.type().startsWith("image/") ? "a picture" : attachment.type();
        };
        return what + " (" + size(attachment.bytes()) + ")";
    }

    /**
     * A size in words.
     *
     * @param bytes the size in bytes
     * @return the size, such as {@code 512 bytes}, {@code 4.2 KB} or {@code 12 MB}
     */
    static String size(long bytes) {
        if (bytes < 1_000) {
            return bytes == 1 ? "1 byte" : bytes + " bytes";
        }
        double value = bytes < 1_000_000 ? bytes / 1_000.0 : bytes / 1_000_000.0;
        String unit = bytes < 1_000_000 ? " KB" : " MB";
        return (value < 10 ? String.format(Locale.ROOT, "%.1f", value) : String.valueOf(Math.round(value))) + unit;
    }

    private static String when(Instant instant, ZoneId zone) {
        return WHEN.format(instant.atZone(zone));
    }
}
