package network.ike.kourier.station.app;

import network.ike.kourier.mail.reading.Attachment;
import network.ike.kourier.mail.reading.Block;
import network.ike.kourier.mail.reading.Body;
import network.ike.kourier.mail.reading.Correspondent;
import network.ike.kourier.mail.reading.MailReading;
import network.ike.kourier.mail.reading.Picture;
import network.ike.kourier.mail.reading.Run;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;

/**
 * Writes a message's reading as the {@code message} object of the {@code curator-waiting} answer.
 *
 * <p>A value that says nothing is left out: a run is {@code {"text": …}} unless it is bold, a link
 * and so on; a block has a level, a marker, a quote depth and an indent only when they are not
 * none. {@code plain} is written only when the sender gave the plain form separately; otherwise
 * {@code formatted} is the message's one body.
 */
final class ReadingJson {

    private ReadingJson() {
    }

    /**
     * Writes a reading.
     *
     * @param reading the reading
     * @param into    the object to write it into
     */
    static void write(MailReading reading, ObjectNode into) {
        into.put("subject", reading.subject());
        correspondents(reading.from(), into.putArray("from"));
        correspondents(reading.to(), into.putArray("to"));
        correspondents(reading.cc(), into.putArray("cc"));
        correspondents(reading.replyTo(), into.putArray("replyTo"));
        if (reading.sent().isPresent()) {
            into.put("sent", reading.sent().get().toString());
        } else {
            into.putNull("sent");
        }
        into.put("mailingList", reading.mailingList());
        body(reading.formatted(), into.putObject("formatted"));
        if (reading.twoForms()) {
            body(reading.plain(), into.putObject("plain"));
        }
        ArrayNode attachments = into.putArray("attachments");
        for (Attachment attachment : reading.attachments()) {
            ObjectNode one = attachments.addObject();
            one.put("name", attachment.name());
            one.put("type", attachment.type());
            one.put("bytes", attachment.bytes());
        }
        ArrayNode pictures = into.putArray("pictures");
        for (Picture picture : reading.pictures()) {
            if (picture.source() != Picture.Source.INSIDE && picture.source() != Picture.Source.REMOTE) {
                continue;
            }
            ObjectNode one = pictures.addObject();
            one.put("id", picture.id());
            one.put("source", picture.source().word());
            if (picture.width() > 0) {
                one.put("width", picture.width());
            }
            if (picture.height() > 0) {
                one.put("height", picture.height());
            }
        }
        into.put("trackers", reading.pictures(Picture.Source.TRACKING).size());
        into.put("refused", reading.pictures(Picture.Source.REFUSED).size());
    }

    private static void correspondents(List<Correspondent> correspondents, ArrayNode into) {
        for (Correspondent correspondent : correspondents) {
            ObjectNode one = into.addObject();
            one.put("name", correspondent.name());
            one.put("address", correspondent.address());
        }
    }

    private static void body(Body body, ObjectNode into) {
        into.put("truncated", body.truncated());
        ArrayNode blocks = into.putArray("blocks");
        for (Block block : body.blocks()) {
            ObjectNode one = blocks.addObject();
            one.put("kind", block.kind().word());
            if (block.level() != 0) {
                one.put("level", block.level());
            }
            if (!block.marker().isEmpty()) {
                one.put("marker", block.marker());
            }
            if (block.quote() != 0) {
                one.put("quote", block.quote());
            }
            if (block.indent() != 0) {
                one.put("indent", block.indent());
            }
            if (block.runs().isEmpty()) {
                continue;
            }
            ArrayNode runs = one.putArray("runs");
            for (Run run : block.runs()) {
                ObjectNode r = runs.addObject();
                r.put("text", run.text());
                flag(r, "bold", run.bold());
                flag(r, "italic", run.italic());
                flag(r, "code", run.code());
                flag(r, "struck", run.struck());
                flag(r, "picture", run.picture());
                if (!run.image().isEmpty()) {
                    r.put("image", run.image());
                }
                if (!run.link().isEmpty()) {
                    r.put("link", run.link());
                }
                if (!run.goesTo().isEmpty()) {
                    r.put("goesTo", run.goesTo());
                }
            }
        }
    }

    private static void flag(ObjectNode into, String name, boolean value) {
        if (value) {
            into.put(name, true);
        }
    }
}
