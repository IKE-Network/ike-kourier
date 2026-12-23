package network.ike.kourier.mail.reading;

import java.util.Objects;

/**
 * A picture the designed body of a message names.
 *
 * <p>A picture is told apart by where its bytes are and by what asking for them would do. One the
 * message carries inside itself costs nothing to show. One on a server is fetched only by a station
 * that is allowed to, since the request tells the sender that the message arrived. One that is
 * there to report the reading of the message is never asked for.
 *
 * @param id      the picture's name within the reading, which the run at its place carries
 * @param source  where the picture's bytes are, or why it is never asked for
 * @param address the {@code https} address of a picture on a server; the empty string otherwise
 * @param width   the width the message declares for it in pixels, or zero when it declares none
 * @param height  the height the message declares for it in pixels, or zero when it declares none
 * @param why     why a tracking or refused picture is never asked for; the empty string otherwise
 * @param bytes   the bytes of a picture the message carries; empty otherwise
 */
public record Picture(String id, Source source, String address, int width, int height, String why, byte[] bytes) {

    /** Where a picture's bytes are, or why it is never asked for. */
    public enum Source {
        /** The message carries the picture inside itself. */
        INSIDE,
        /** The picture is on a server, at an address a station may ask over an encrypted connection. */
        REMOTE,
        /** The picture is there to report that the message was read: it is never asked for. */
        TRACKING,
        /** The picture cannot be asked for safely, or is not one this reading can give. */
        REFUSED;

        /**
         * The source as a lower-case word, for a station's answers.
         *
         * @return the word
         */
        public String word() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    /**
     * Checks the parts.
     *
     * @param id      the name
     * @param source  the source
     * @param address the address
     * @param width   the declared width
     * @param height  the declared height
     * @param why     the reason
     * @param bytes   the bytes
     */
    public Picture {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(address, "address");
        Objects.requireNonNull(why, "why");
        Objects.requireNonNull(bytes, "bytes");
    }

    /**
     * The same picture, refused.
     *
     * @param reason why it cannot be given
     * @return the refused picture
     */
    Picture refused(String reason) {
        return new Picture(id, Source.REFUSED, "", width, height, reason, new byte[0]);
    }

    /**
     * The same picture, with the bytes the message carries for it.
     *
     * @param carried the bytes
     * @return the picture inside the message
     */
    Picture carrying(byte[] carried) {
        return new Picture(id, Source.INSIDE, "", width, height, "", carried);
    }
}
