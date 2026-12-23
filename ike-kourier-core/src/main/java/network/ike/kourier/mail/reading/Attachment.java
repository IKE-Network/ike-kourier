package network.ike.kourier.mail.reading;

import java.util.Objects;

/**
 * A part of a message that is not its text: a file, a picture sent beside the text, a calendar
 * invitation, a signature. It is named and measured, and never opened.
 *
 * @param name  the file name the message gives, empty when it gives none
 * @param type  the content type, such as {@code application/pdf}
 * @param bytes the size of its content, in bytes
 */
public record Attachment(String name, String type, long bytes) {

    /**
     * Checks the text values are present.
     *
     * @param name  the name
     * @param type  the type
     * @param bytes the size
     */
    public Attachment {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(type, "type");
    }
}
