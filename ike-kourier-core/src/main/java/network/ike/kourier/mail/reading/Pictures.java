package network.ike.kourier.mail.reading;

import java.util.ArrayList;
import java.util.List;

/**
 * The pictures found while a designed body is read. The numbering is shared by every body of one
 * message, so a picture's name is its own within the whole reading.
 */
final class Pictures {

    /** The most pictures of one message that are named; a body with more is not a message to read. */
    static final int MOST = 300;

    private final int[] numbering;
    private final List<Picture> found = new ArrayList<>();

    /**
     * Starts a collection.
     *
     * @param numbering the count of pictures named so far in the message, which this collection adds to
     */
    Pictures(int[] numbering) {
        this.numbering = numbering;
    }

    /**
     * Records a picture.
     *
     * @param source  where its bytes are, or why it is never asked for
     * @param address the address, or for a picture inside the message the reference the body makes
     * @param width   the declared width, or {@link PictureRules#UNDECLARED}
     * @param height  the declared height, or {@link PictureRules#UNDECLARED}
     * @param why     why it is never asked for, or the empty string
     * @return the picture's name, or the empty string when the message has too many to name
     */
    String add(Picture.Source source, String address, int width, int height, String why) {
        if (numbering[0] >= MOST) {
            return "";
        }
        String id = "p" + ++numbering[0];
        found.add(new Picture(id, source, address, Math.max(0, width), Math.max(0, height), why, new byte[0]));
        return id;
    }

    /**
     * The pictures recorded.
     *
     * @return the pictures, in the order they were found
     */
    List<Picture> found() {
        return found;
    }
}
