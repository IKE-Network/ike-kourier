package network.ike.kourier.curator.view;

import javafx.scene.image.Image;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * The pictures of one waiting message, as its station gives them: the bytes of those that may be
 * shown, and what became of the others. The view never asks a server for a picture; the station
 * does, and says here what it did.
 *
 * @param answered whether a station answered; false for a message whose pictures are not yet known
 * @param sender   the mail address the message is from; the empty string when it names none or several
 * @param proven   whether the owner's mail service proved that the message is from that address
 * @param safe     whether the owner named the sender as safe
 * @param remote   {@code none} when the message has no picture on a server, {@code loaded} when the
 *                 station asked for them, {@code not-loaded} otherwise
 * @param trackers the number of pictures that are there to report the reading, which nothing shows
 * @param shown    the pictures that may be shown, by name
 * @param tracking the names of the pictures the station fetched and found to be tracking
 * @param failed   the number of pictures the station asked for and did not get
 */
record Pictures(boolean answered, String sender, boolean proven, boolean safe, String remote, int trackers,
                Map<String, Shown> shown, Set<String> tracking, int failed) {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** The most pixels a picture is decoded to; a larger one is decoded smaller. */
    private static final double MOST_PIXELS = 8_000_000;

    /** What is known of a message's pictures before its station has answered. */
    static final Pictures NONE = new Pictures(false, "", false, false, "none", 0, Map.of(), Set.of(), 0);

    /**
     * A picture that may be shown.
     *
     * @param image  the picture, decoded
     * @param width  the width of the picture's file in pixels
     * @param height the height of the picture's file in pixels
     */
    record Shown(Image image, int width, int height) {
    }

    Pictures {
        shown = Map.copyOf(shown);
        tracking = Set.copyOf(tracking);
    }

    /**
     * Reads a station's answer and decodes its pictures. This may run on any thread.
     *
     * @param json the answer to {@code curator-pictures}
     * @return the pictures
     */
    static Pictures parse(String json) {
        JsonNode root = JSON.readTree(json);
        Map<String, Shown> shown = new HashMap<>();
        Set<String> tracking = new HashSet<>();
        int failed = 0;
        for (JsonNode one : root.path("pictures")) {
            String id = one.path("id").asString("");
            switch (one.path("state").asString("")) {
                case "shown" -> {
                    int width = one.path("width").asInt(0);
                    int height = one.path("height").asInt(0);
                    Image image = decode(Base64.getDecoder().decode(one.path("data").asString("")), width, height);
                    if (image == null) {
                        failed++;
                    } else {
                        shown.put(id, new Shown(image, width, height));
                    }
                }
                case "tracking" -> tracking.add(id);
                case "failed" -> failed++;
                default -> {
                }
            }
        }
        JsonNode sender = root.path("sender");
        return new Pictures(true, sender.path("address").asString(""), sender.path("proven").asBoolean(false),
                sender.path("safe").asBoolean(false), root.path("remote").asString("none"),
                root.path("trackers").asInt(0), shown, tracking, failed);
    }

    /** Decodes a picture, to fewer pixels than its file has when the file is very large. */
    private static Image decode(byte[] bytes, int width, int height) {
        if (bytes.length == 0 || width < 1 || height < 1) {
            return null;
        }
        double pixels = (double) width * height;
        double scale = pixels > MOST_PIXELS ? Math.sqrt(MOST_PIXELS / pixels) : 1;
        Image image = scale < 1
                ? new Image(new ByteArrayInputStream(bytes), Math.floor(width * scale), 0, true, true)
                : new Image(new ByteArrayInputStream(bytes));
        return image.isError() || image.getWidth() < 1 ? null : image;
    }

    /**
     * Whether a picture may be shown.
     *
     * @param id the picture's name
     * @return whether its bytes are here
     */
    boolean shows(String id) {
        return shown.containsKey(id);
    }

    /**
     * Whether pictures on a server wait to be loaded.
     *
     * @return whether the message has pictures on a server that the station has not asked for
     */
    boolean notLoaded() {
        return remote.equals("not-loaded");
    }
}
