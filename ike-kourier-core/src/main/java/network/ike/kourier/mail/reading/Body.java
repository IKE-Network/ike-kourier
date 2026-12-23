package network.ike.kourier.mail.reading;

import java.util.List;

/**
 * One form of a message's body, as blocks.
 *
 * @param blocks    the blocks, in reading order
 * @param truncated whether the body had more text than is kept and the rest was cut
 */
public record Body(List<Block> blocks, boolean truncated) {

    /** The most characters of one body that are kept. */
    public static final int LIMIT = 60_000;

    /**
     * Copies the blocks.
     *
     * @param blocks    the blocks
     * @param truncated whether it was cut
     */
    public Body {
        blocks = List.copyOf(blocks);
    }

    /**
     * The body's text with nothing of how it is drawn, one block to a line.
     *
     * @return the text
     */
    public String text() {
        StringBuilder text = new StringBuilder();
        for (Block block : blocks) {
            text.append(block.text()).append('\n');
        }
        return text.toString();
    }
}
