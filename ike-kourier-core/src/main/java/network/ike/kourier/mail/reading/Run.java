package network.ike.kourier.mail.reading;

import java.util.Objects;

/**
 * A stretch of a block's text that is drawn one way.
 *
 * @param text    the text; a line break inside a block is a newline. For a picture, its
 *                description, empty when the message gives none
 * @param bold    whether it is bold
 * @param italic  whether it is italic
 * @param code    whether it is set in a fixed-width face
 * @param struck  whether it is struck through
 * @param picture whether it stands for a picture
 * @param link    the address the text links to, with an {@code http}, {@code https} or
 *                {@code mailto} scheme; empty when it is no link
 * @param goesTo  the host or mail address the link goes to, given only when the link's text
 *                names another one; otherwise empty
 * @param image   for a picture's place, the name of the picture in the reading when it has one that may be
 *                shown; the empty string otherwise
 */
public record Run(String text, boolean bold, boolean italic, boolean code, boolean struck, boolean picture,
                  String link, String goesTo, String image) {

    /**
     * Checks the text values are present.
     *
     * @param text    the text
     * @param bold    bold
     * @param italic  italic
     * @param code    fixed-width
     * @param struck  struck through
     * @param picture a picture's place
     * @param link    the link's address
     * @param goesTo  where the link goes, when its text says otherwise
     * @param image   the picture's name
     */
    public Run {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(link, "link");
        Objects.requireNonNull(goesTo, "goesTo");
        Objects.requireNonNull(image, "image");
    }

    /**
     * A run of plain text.
     *
     * @param text the text
     * @return the run
     */
    public static Run of(String text) {
        return new Run(text, false, false, false, false, false, "", "", "");
    }

    /**
     * Whether another run is drawn the same way and may be joined to this one.
     *
     * @param other the other run
     * @return whether everything but the text is equal, and neither is a picture
     */
    boolean sameStyle(Run other) {
        return !picture && !other.picture && bold == other.bold && italic == other.italic && code == other.code
                && struck == other.struck && link.equals(other.link) && goesTo.equals(other.goesTo);
    }

    /**
     * The same run with other text.
     *
     * @param newText the text
     * @return the run
     */
    Run withText(String newText) {
        return new Run(newText, bold, italic, code, struck, picture, link, goesTo, image);
    }
}
