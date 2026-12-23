package network.ike.kourier.mail.reading;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * One block of a message's body.
 *
 * @param kind   what the block is
 * @param level  a heading's level, 1 to 6; otherwise 0
 * @param marker a list item's bullet or number, such as {@code •} or {@code 2.}; otherwise empty
 * @param quote  how deep the block is in quoted text: 0 for the message's own words
 * @param indent how deep the block is in lists: 0 outside any list
 * @param runs   the block's text; none for a rule
 */
public record Block(Kind kind, int level, String marker, int quote, int indent, List<Run> runs) {

    /** What a block is. */
    public enum Kind {
        /** A paragraph. */
        PARAGRAPH,
        /** A heading. */
        HEADING,
        /** An item of a list. */
        ITEM,
        /** Text whose spaces and line breaks are kept and that is set in a fixed-width face. */
        PREFORMATTED,
        /** A line across the page. */
        RULE;

        /**
         * The kind's word in JSON.
         *
         * @return a lower-case word
         */
        public String word() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /**
     * Checks the values and copies the runs.
     *
     * @param kind   the kind
     * @param level  the level
     * @param marker the marker
     * @param quote  the quote depth
     * @param indent the list depth
     * @param runs   the runs
     */
    public Block {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(marker, "marker");
        runs = List.copyOf(runs);
    }

    /**
     * A paragraph of plain text in the message's own words.
     *
     * @param text the text
     * @return the block
     */
    public static Block paragraph(String text) {
        return new Block(Kind.PARAGRAPH, 0, "", 0, 0, List.of(Run.of(text)));
    }

    /**
     * The block's text with nothing of how it is drawn.
     *
     * @return the runs' text joined; a picture gives its description
     */
    public String text() {
        StringBuilder text = new StringBuilder();
        for (Run run : runs) {
            text.append(run.text());
        }
        return text.toString();
    }
}
