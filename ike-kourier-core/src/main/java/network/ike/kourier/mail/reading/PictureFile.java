package network.ike.kourier.mail.reading;

import java.util.Optional;

/**
 * What the first bytes of a picture file say it is: its format and its size in pixels. Nothing is
 * decoded to find out, so a file made to exhaust a decoder is measured before anything draws it.
 *
 * @param type   {@code image/png}, {@code image/jpeg} or {@code image/gif}
 * @param width  the width in pixels
 * @param height the height in pixels
 */
public record PictureFile(String type, int width, int height) {

    /** The longest side, in pixels, of a picture that is drawn. */
    public static final int LONGEST_SIDE = 12_000;

    /** The most pixels of a picture that is drawn. */
    public static final long MOST_PIXELS = 50_000_000L;

    /**
     * Reads the format and size from a file's bytes.
     *
     * @param bytes the file
     * @return what it is, or empty when it is not a PNG, JPEG or GIF picture that says its size
     */
    public static Optional<PictureFile> of(byte[] bytes) {
        if (bytes.length >= 24 && unsigned(bytes, 0) == 0x89 && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G'
                && bytes[12] == 'I' && bytes[13] == 'H' && bytes[14] == 'D' && bytes[15] == 'R') {
            return sized("image/png", big(bytes, 16, 4), big(bytes, 20, 4));
        }
        if (bytes.length >= 10 && bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == '8'
                && (bytes[4] == '7' || bytes[4] == '9') && bytes[5] == 'a') {
            return sized("image/gif", unsigned(bytes, 6) | unsigned(bytes, 7) << 8,
                    unsigned(bytes, 8) | unsigned(bytes, 9) << 8);
        }
        if (bytes.length >= 4 && unsigned(bytes, 0) == 0xFF && unsigned(bytes, 1) == 0xD8) {
            return jpeg(bytes);
        }
        return Optional.empty();
    }

    /**
     * Whether the picture is no bigger than two pixels a side: too small to show anything, which is
     * what a picture sent to report a reading is.
     *
     * @return whether it is a speck
     */
    public boolean speck() {
        return width <= 2 && height <= 2;
    }

    /**
     * Whether the picture is of a size that is drawn.
     *
     * @return whether neither side nor the whole is too large
     */
    public boolean drawable() {
        return width <= LONGEST_SIDE && height <= LONGEST_SIDE && (long) width * height <= MOST_PIXELS;
    }

    /** The size is in the first start-of-frame segment; the segments before it are stepped over. */
    private static Optional<PictureFile> jpeg(byte[] bytes) {
        int at = 2;
        while (at + 9 < bytes.length) {
            if (unsigned(bytes, at) != 0xFF) {
                return Optional.empty();
            }
            int marker = unsigned(bytes, at + 1);
            if (marker == 0xFF) {
                at++;
                continue;
            }
            if (marker == 0xD9 || marker == 0xDA) {
                return Optional.empty();
            }
            boolean frame = marker >= 0xC0 && marker <= 0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC;
            if (frame) {
                return sized("image/jpeg", (int) big(bytes, at + 7, 2), (int) big(bytes, at + 5, 2));
            }
            at += 2 + (int) big(bytes, at + 2, 2);
        }
        return Optional.empty();
    }

    private static Optional<PictureFile> sized(String type, long width, long height) {
        if (width < 1 || height < 1 || width > Integer.MAX_VALUE || height > Integer.MAX_VALUE) {
            return Optional.empty();
        }
        return Optional.of(new PictureFile(type, (int) width, (int) height));
    }

    private static int unsigned(byte[] bytes, int at) {
        return bytes[at] & 0xFF;
    }

    private static long big(byte[] bytes, int at, int count) {
        long value = 0;
        for (int i = 0; i < count; i++) {
            value = value << 8 | unsigned(bytes, at + i);
        }
        return value;
    }
}
