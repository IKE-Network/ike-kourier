package network.ike.kourier.curator.view;

import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * A waiting kourier's message as the station read it for a person: its headers, and its body as
 * blocks. The view draws the blocks; it never sees the message's HTML and loads nothing.
 *
 * @param subject          the Subject line
 * @param from             who the message says it is from
 * @param to               who it is to
 * @param cc               who it is copied to
 * @param replyTo          who a reply goes to, when the message names someone
 * @param sent             the time the message says it was sent, when it says
 * @param mailingList      the mailing list it came through, or empty
 * @param formatted        the body as the sender designed it, or the message's one body
 * @param plain            the body as plain text, when the sender gave it separately
 * @param attachments      the parts that are not text
 * @param pictures    the pictures the designed body has a place for: those the message carries and those
 *                    on a server
 * @param trackers    the number of pictures the station found to be there to report the reading, which
 *                    it never asks for
 */
public record Message(String subject, List<Correspondent> from, List<Correspondent> to, List<Correspondent> cc,
                      List<Correspondent> replyTo, Optional<Instant> sent, String mailingList, Body formatted,
                      Optional<Body> plain, List<Attachment> attachments, List<Slot> pictures, int trackers) {

    /**
     * A person or mailbox a header names.
     *
     * @param name    the name beside the address, or empty
     * @param address the mail address
     */
    public record Correspondent(String name, String address) {

        /**
         * The correspondent as a header writes it.
         *
         * @return the name with the address in angle brackets, or the address alone
         */
        public String shown() {
            return name.isEmpty() ? address : address.isEmpty() ? name : name + " <" + address + ">";
        }
    }

    /**
     * A picture the designed body has a place for.
     *
     * @param id     the picture's name, which the run at its place carries
     * @param remote whether the picture is on a server; otherwise the message carries it
     * @param width  the width the message declares for it in pixels, or zero
     * @param height the height the message declares for it in pixels, or zero
     */
    public record Slot(String id, boolean remote, int width, int height) {
    }

    /**
     * A part of the message that is not its text.
     *
     * @param name  the file name, or empty
     * @param type  the content type
     * @param bytes the size of its content
     */
    public record Attachment(String name, String type, long bytes) {
    }

    /**
     * One form of the body.
     *
     * @param blocks    the blocks, in reading order
     * @param truncated whether the station cut the body short
     */
    public record Body(List<Block> blocks, boolean truncated) {

        /**
         * Copies the blocks.
         *
         * @param blocks    the blocks
         * @param truncated whether it was cut
         */
        public Body {
            blocks = List.copyOf(blocks);
        }
    }

    /**
     * One block of a body.
     *
     * @param kind   {@code paragraph}, {@code heading}, {@code item}, {@code preformatted} or
     *               {@code rule}; a kind this view does not know is drawn as a paragraph
     * @param level  a heading's level
     * @param marker a list item's bullet or number
     * @param quote  how deep the block is in quoted text
     * @param indent how deep the block is in lists
     * @param runs   the block's text
     */
    public record Block(String kind, int level, String marker, int quote, int indent, List<Run> runs) {

        /**
         * Copies the runs.
         *
         * @param kind   the kind
         * @param level  the level
         * @param marker the marker
         * @param quote  the quote depth
         * @param indent the list depth
         * @param runs   the runs
         */
        public Block {
            runs = List.copyOf(runs);
        }

        /**
         * A paragraph of plain text.
         *
         * @param text the text
         * @return the block
         */
        public static Block paragraph(String text) {
            return new Block("paragraph", 0, "", 0, 0,
                    List.of(new Run(text, false, false, false, false, false, "", "", "")));
        }
    }

    /**
     * A stretch of a block's text drawn one way.
     *
     * @param text    the text; for a picture, its description
     * @param bold    whether it is bold
     * @param italic  whether it is italic
     * @param code    whether it is set in a fixed-width face
     * @param struck  whether it is struck through
     * @param picture whether it stands for a picture
     * @param link    the address it links to, or empty
     * @param goesTo  where the link goes, given only when the link's text names somewhere else
     * @param image   the name of the picture at a picture's place, when it has one that may be shown
     */
    public record Run(String text, boolean bold, boolean italic, boolean code, boolean struck, boolean picture,
                      String link, String goesTo, String image) {
    }

    /**
     * Copies the lists.
     *
     * @param subject          the subject
     * @param from             from
     * @param to               to
     * @param cc               copied to
     * @param replyTo          reply to
     * @param sent             sent time
     * @param mailingList      mailing list
     * @param formatted        the designed body
     * @param plain            the plain body
     * @param attachments      the attachments
     * @param pictures    the pictures
     * @param trackers    the tracking pictures
     */
    public Message {
        from = List.copyOf(from);
        to = List.copyOf(to);
        cc = List.copyOf(cc);
        replyTo = List.copyOf(replyTo);
        attachments = List.copyOf(attachments);
        pictures = List.copyOf(pictures);
    }

    /**
     * Reads the {@code message} object of the {@code curator-waiting} answer. A value the station
     * left out is read as none: no flag, no link, level and depths of zero.
     *
     * @param node the object
     * @return the message
     */
    static Message parse(JsonNode node) {
        JsonNode sent = node.path("sent");
        List<Attachment> attachments = new ArrayList<>();
        for (JsonNode one : node.path("attachments")) {
            attachments.add(new Attachment(one.path("name").asString(""), one.path("type").asString(""),
                    one.path("bytes").asLong(0)));
        }
        return new Message(node.path("subject").asString(""), correspondents(node.path("from")),
                correspondents(node.path("to")), correspondents(node.path("cc")), correspondents(node.path("replyTo")),
                sent.isString() ? Optional.of(Instant.parse(sent.asString())) : Optional.empty(),
                node.path("mailingList").asString(""), body(node.path("formatted")),
                node.has("plain") ? Optional.of(body(node.path("plain"))) : Optional.empty(), attachments,
                slots(node.path("pictures")), node.path("trackers").asInt(0));
    }

    private static List<Slot> slots(JsonNode node) {
        List<Slot> read = new ArrayList<>();
        for (JsonNode one : node) {
            read.add(new Slot(one.path("id").asString(""), one.path("source").asString("").equals("remote"),
                    one.path("width").asInt(0), one.path("height").asInt(0)));
        }
        return read;
    }

    private static List<Correspondent> correspondents(JsonNode node) {
        List<Correspondent> read = new ArrayList<>();
        for (JsonNode one : node) {
            read.add(new Correspondent(one.path("name").asString(""), one.path("address").asString("")));
        }
        return read;
    }

    private static Body body(JsonNode node) {
        List<Block> blocks = new ArrayList<>();
        for (JsonNode one : node.path("blocks")) {
            List<Run> runs = new ArrayList<>();
            for (JsonNode run : one.path("runs")) {
                runs.add(new Run(run.path("text").asString(""), run.path("bold").asBoolean(false),
                        run.path("italic").asBoolean(false), run.path("code").asBoolean(false),
                        run.path("struck").asBoolean(false), run.path("picture").asBoolean(false),
                        run.path("link").asString(""), run.path("goesTo").asString(""),
                        run.path("image").asString("")));
            }
            blocks.add(new Block(one.path("kind").asString("paragraph"), one.path("level").asInt(0),
                    one.path("marker").asString(""), one.path("quote").asInt(0), one.path("indent").asInt(0), runs));
        }
        return new Body(blocks, node.path("truncated").asBoolean(false));
    }
}
