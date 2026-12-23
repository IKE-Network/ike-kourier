package network.ike.kourier.mail.reading;

import java.util.ArrayList;
import java.util.List;

/**
 * Collects the blocks of a body as its text arrives: joins runs drawn the same way, makes one space
 * of any run of white space as HTML does, drops blocks with nothing in them, and stops keeping
 * text at a limit.
 */
final class BlockWriter {

    /** The most blocks of one body that are kept. */
    static final int MOST_BLOCKS = 4_000;

    private final List<Block> blocks = new ArrayList<>();
    private final List<Run> runs = new ArrayList<>();
    private final int limit;
    private int kept;
    private boolean truncated;
    private Block.Kind kind = Block.Kind.PARAGRAPH;
    private int level;
    private String marker = "";
    private boolean pendingSpace;
    private int quote;
    private int indent;

    /**
     * Makes a writer.
     *
     * @param limit the most characters it keeps
     * @param quote how deep in quoted text its blocks start
     */
    BlockWriter(int limit, int quote) {
        this.limit = Math.max(0, limit);
        this.quote = quote;
    }

    /**
     * A writer for a part of this one's body, such as one cell of a table row: it starts where this
     * one stands and keeps no more than this one still may.
     *
     * @return the writer
     */
    BlockWriter part() {
        BlockWriter part = new BlockWriter(limit - kept, quote);
        part.indent = indent;
        return part;
    }

    /** How deep in quoted text the next block is. */
    int quote() {
        return quote;
    }

    /** Sets how deep in quoted text the next block is; the block under way is ended first. */
    void quote(int depth) {
        if (depth != quote) {
            end();
            quote = Math.max(0, depth);
        }
    }

    /** How deep in lists the next block is. */
    int indent() {
        return indent;
    }

    /** Sets how deep in lists the next block is; the block under way is ended first. */
    void indent(int depth) {
        if (depth != indent) {
            end();
            indent = Math.max(0, depth);
        }
    }

    /** Whether the limit is reached and nothing more is kept. */
    boolean full() {
        return truncated;
    }

    /** Whether the block under way has anything in it. */
    boolean hasContent() {
        return !runs.isEmpty();
    }

    /**
     * Adds text in which any run of white space counts as one space, as in HTML.
     *
     * @param text  the text
     * @param style a run that is drawn as the text is to be; its own text is not used
     */
    void text(String text, Run style) {
        String clean = Texts.clean(text);
        StringBuilder word = new StringBuilder();
        for (int i = 0; i < clean.length(); i++) {
            char c = clean.charAt(i);
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f') {
                flush(word, style);
                pendingSpace = hasContent() && !endsWithLineBreak();
            } else {
                word.append(c);
            }
        }
        flush(word, style);
    }

    private void flush(StringBuilder word, Run style) {
        if (word.isEmpty()) {
            return;
        }
        if (pendingSpace) {
            space(style);
            pendingSpace = false;
        }
        append(word.toString(), style);
        word.setLength(0);
    }

    /**
     * A space between two words belongs to whichever of the two runs it does not show in: a space
     * that is underlined as a link or struck through is seen.
     */
    private void space(Run next) {
        Run last = runs.isEmpty() ? null : runs.getLast();
        if (last != null && (last.sameStyle(next) || (!last.picture() && !shows(last)))) {
            append(" ", last);
        } else if (!shows(next)) {
            append(" ", next);
        } else {
            append(" ", Run.of(""));
        }
    }

    private static boolean shows(Run run) {
        return !run.link().isEmpty() || run.struck();
    }

    /**
     * Adds text whose spaces and line breaks are kept.
     *
     * @param text  the text
     * @param style a run that is drawn as the text is to be
     */
    void verbatim(String text, Run style) {
        String clean = Texts.clean(text).replace("\r\n", "\n").replace('\r', '\n').replace("\t", "    ");
        if (!hasContent()) {
            clean = clean.replaceFirst("^\n+", "");
        }
        if (!clean.isEmpty()) {
            append(clean, style);
        }
        pendingSpace = false;
    }

    /**
     * Adds the place of a picture.
     *
     * @param description what the message says the picture shows, empty when it says nothing
     * @param style       a run that carries the link the picture has, if any
     * @param image       the picture's name in the reading, or the empty string when it has none that may be
     *                    shown
     */
    void picture(String description, Run style, String image) {
        if (truncated) {
            return;
        }
        if (pendingSpace) {
            space(style);
            pendingSpace = false;
        }
        String text = Texts.clean(description).replaceAll("\\s+", " ").strip();
        if (text.length() > 200) {
            text = text.substring(0, 200) + "…";
        }
        kept += text.length() + 1;
        runs.add(new Run(text, false, false, false, false, true, style.link(), style.goesTo(), image));
    }

    /** Breaks the line; a second break in a row ends the paragraph instead. */
    void lineBreak() {
        pendingSpace = false;
        if (!hasContent()) {
            return;
        }
        if (endsWithLineBreak()) {
            end();
            return;
        }
        Run last = runs.getLast();
        append("\n", last.picture() ? Run.of("") : last);
    }

    private boolean endsWithLineBreak() {
        return !runs.isEmpty() && runs.getLast().text().endsWith("\n") && !runs.getLast().picture();
    }

    private void append(String text, Run style) {
        if (truncated) {
            return;
        }
        String kept = text;
        if (this.kept + text.length() > limit) {
            int room = Math.max(0, limit - this.kept);
            if (room > 0 && Character.isHighSurrogate(text.charAt(room - 1))) {
                room--;
            }
            kept = text.substring(0, room);
            truncated = true;
        }
        if (kept.isEmpty()) {
            return;
        }
        this.kept += kept.length();
        Run last = runs.isEmpty() ? null : runs.getLast();
        if (last != null && last.sameStyle(style)) {
            runs.set(runs.size() - 1, last.withText(last.text() + kept));
        } else {
            runs.add(style.withText(kept));
        }
    }

    /**
     * Ends the block under way and says what the next block with anything in it is.
     *
     * @param kind   the kind
     * @param level  a heading's level, otherwise 0
     * @param marker a list item's marker, otherwise empty
     */
    void next(Block.Kind kind, int level, String marker) {
        end();
        this.kind = kind;
        this.level = level;
        this.marker = marker;
    }

    /** Ends the block under way; what follows is a paragraph. */
    void close() {
        end();
        kind = Block.Kind.PARAGRAPH;
        level = 0;
        marker = "";
    }

    /**
     * Ends the block under way. A block with nothing in it is dropped, and the kind said for it
     * stands for the next one.
     */
    void end() {
        pendingSpace = false;
        trimEnd();
        if (runs.isEmpty()) {
            return;
        }
        add(new Block(kind, level, marker, quote, indent, runs));
        runs.clear();
        kind = Block.Kind.PARAGRAPH;
        level = 0;
        marker = "";
    }

    private void trimEnd() {
        while (!runs.isEmpty()) {
            Run last = runs.getLast();
            if (last.picture()) {
                return;
            }
            String text = last.text().stripTrailing();
            if (text.isEmpty()) {
                runs.removeLast();
            } else {
                runs.set(runs.size() - 1, last.withText(text));
                return;
            }
        }
    }

    /** Ends the block under way and adds a rule, unless one was just added. */
    void rule() {
        end();
        if (!blocks.isEmpty() && blocks.getLast().kind() == Block.Kind.RULE && blocks.getLast().quote() == quote) {
            return;
        }
        add(new Block(Block.Kind.RULE, 0, "", quote, indent, List.of()));
    }

    /**
     * Adds a finished block, as one a part's writer made.
     *
     * @param block the block
     */
    void add(Block block) {
        if (blocks.size() >= MOST_BLOCKS) {
            truncated = true;
            return;
        }
        blocks.add(block);
    }

    /**
     * Counts text a part's writer kept against this writer's limit.
     *
     * @param part the part's writer, finished
     */
    void took(BlockWriter part) {
        kept += part.kept;
        truncated |= part.truncated;
    }

    /**
     * Ends the block under way and gives what was written.
     *
     * @return the blocks
     */
    List<Block> blocks() {
        end();
        return List.copyOf(blocks);
    }

    /** Whether text was left out because the limit was reached. */
    boolean truncated() {
        return truncated;
    }
}
