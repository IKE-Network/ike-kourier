package network.ike.kourier.mail.reading;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the HTML form of a message's body into blocks.
 *
 * <p>The page a sender designs is a layout: tables inside tables, pictures, styles. A person who
 * decides what to do with a message needs its words, in order, and its links. So a table is read
 * cell by cell in reading order; a row of short cells is one line; what the message hides is left
 * out; a picture is given by its description and its name, and is never loaded here; and a link is kept only when it
 * is a web or mail address.
 */
final class HtmlBlocks {

    /** How deep in elements the reader goes; what is deeper is left out. */
    private static final int MAXIMUM_DEPTH = 256;

    /** The longest cell that may be one of several on a line. */
    private static final int SHORT_CELL = 60;

    /** The longest line a row of cells may make. */
    private static final int LONGEST_ROW = 160;

    private static final Set<String> LEFT_OUT = Set.of("script", "style", "head", "title", "meta", "link", "noscript",
            "template", "svg", "math", "iframe", "frame", "frameset", "object", "embed", "applet", "audio", "video",
            "canvas", "map", "area", "select", "option", "optgroup", "textarea", "input", "datalist", "base",
            "param", "source", "track");

    private static final Set<String> BLOCKS = Set.of("html", "body", "p", "div", "section", "article", "header",
            "footer", "main", "aside", "nav", "address", "figure", "figcaption", "center", "form", "fieldset",
            "legend", "dl", "dt", "dd", "table", "thead", "tbody", "tfoot", "caption", "td", "th", "details",
            "summary", "hgroup", "menu", "dir");

    private static final Pattern HIDES = Pattern.compile(
            "(?:^|;)\\s*(?:display\\s*:\\s*none|visibility\\s*:\\s*hidden|opacity\\s*:\\s*0(?:\\.0+)?\\s*(?:!|;|$))");
    private static final Pattern NO_HEIGHT = Pattern.compile("(?:^|;)\\s*max-height\\s*:\\s*0(?:px)?\\s*(?:!|;|$)");
    private static final Pattern CLIPPED = Pattern.compile("(?:^|;)\\s*overflow\\s*:\\s*hidden");
    private static final Pattern BOLD = Pattern.compile("font-weight\\s*:\\s*(bold|bolder|normal|lighter|[1-9]00)");
    private static final Pattern ITALIC = Pattern.compile("font-style\\s*:\\s*(italic|oblique|normal)");
    private static final Pattern STRUCK = Pattern.compile("text-decoration[a-z-]*\\s*:[^;]*line-through");
    private static final Pattern AS_BLOCK = Pattern.compile("(?:^|;)\\s*display\\s*:\\s*(block|table|flex|grid|list-item)");
    private static final Pattern TINY = Pattern.compile("(?:^|;)\\s*(?:max-)?(?:width|height)\\s*:\\s*[012](?:px)?\\s*(?:!|;|$)");
    private static final Pattern RULE = Pattern.compile("([^{}]+)\\{([^{}]*)\\}");

    private final BlockWriter out;
    private final Set<Element> hidden;
    private final Deque<int[]> lists = new ArrayDeque<>();
    private final Pictures pictures;
    private boolean preformatted;

    private HtmlBlocks(BlockWriter out, Set<Element> hidden, Pictures pictures) {
        this.out = out;
        this.hidden = hidden;
        this.pictures = pictures;
    }

    /**
     * What reading an HTML body gives.
     *
     * @param blocks    the blocks
     * @param truncated whether text was left out because the limit was reached
     * @param pictures  the pictures the body names: those it may show, and those that are never asked for
     */
    record Result(List<Block> blocks, boolean truncated, List<Picture> pictures) {
    }

    /**
     * Reads a parsed HTML body.
     *
     * @param page  the body
     * @param quote how deep in quoted text the body stands
     * @param limit the most characters to keep
     * @param numbering the count of pictures named so far in the message, which reading adds to
     * @return its blocks
     */
    static Result read(Document page, int quote, int limit, int[] numbering) {
        BlockWriter out = new BlockWriter(limit, quote);
        Pictures pictures = new Pictures(numbering);
        HtmlBlocks reader = new HtmlBlocks(out, hiddenByStyleSheet(page), pictures);
        reader.children(page, Run.of(""), 0);
        return new Result(out.blocks(), out.truncated(), List.copyOf(pictures.found()));
    }

    /**
     * The elements a style sheet of the message hides on a wide screen. Rules inside an at-rule
     * (a narrow screen's, a dark scheme's) are not read, and a rule that would hide the whole
     * message is not believed.
     */
    private static Set<Element> hiddenByStyleSheet(Document page) {
        Set<Element> hidden = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Element sheet : page.select("style")) {
            String css = withoutAtRules(sheet.data().replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("<!--|-->", " "));
            Matcher rule = RULE.matcher(css);
            while (rule.find()) {
                if (!hides(rule.group(2).toLowerCase(Locale.ROOT))) {
                    continue;
                }
                for (String selector : rule.group(1).split(",")) {
                    String one = selector.strip();
                    if (one.isEmpty() || one.indexOf(':') >= 0 || one.equals("*")) {
                        continue;
                    }
                    try {
                        for (Element element : page.select(one)) {
                            if (!element.normalName().equals("body") && !element.normalName().equals("html")) {
                                hidden.add(element);
                            }
                        }
                    } catch (RuntimeException e) {
                        // A selector this reader cannot follow hides nothing.
                    }
                }
            }
        }
        return hidden;
    }

    private static String withoutAtRules(String css) {
        StringBuilder kept = new StringBuilder();
        int i = 0;
        while (i < css.length()) {
            char c = css.charAt(i);
            if (c != '@') {
                kept.append(c);
                i++;
                continue;
            }
            int brace = css.indexOf('{', i);
            int semicolon = css.indexOf(';', i);
            if (brace < 0 || (semicolon >= 0 && semicolon < brace)) {
                i = semicolon < 0 ? css.length() : semicolon + 1;
                continue;
            }
            int depth = 1;
            i = brace + 1;
            while (i < css.length() && depth > 0) {
                char inner = css.charAt(i++);
                depth += inner == '{' ? 1 : inner == '}' ? -1 : 0;
            }
        }
        return kept.toString();
    }

    private static boolean hides(String style) {
        return HIDES.matcher(style).find() || (NO_HEIGHT.matcher(style).find() && CLIPPED.matcher(style).find());
    }

    private boolean hidden(Element element, String style) {
        return element.hasAttr("hidden") || hidden.contains(element) || (!style.isEmpty() && hides(style));
    }

    private void children(Node parent, Run style, int depth) {
        for (Node child : parent.childNodes()) {
            if (out.full()) {
                return;
            }
            node(child, style, depth);
        }
    }

    private void node(Node node, Run style, int depth) {
        if (node instanceof TextNode text) {
            if (preformatted) {
                out.verbatim(text.getWholeText(), style);
            } else {
                out.text(text.getWholeText(), style);
            }
        } else if (node instanceof Element element && depth < MAXIMUM_DEPTH) {
            element(element, style, depth + 1);
        }
    }

    private void element(Element element, Run inherited, int depth) {
        String tag = element.normalName();
        String css = element.attr("style").toLowerCase(Locale.ROOT);
        if (LEFT_OUT.contains(tag) || hidden(element, css)) {
            hiddenPictures(element);
            return;
        }
        Run style = styled(inherited, css);
        switch (tag) {
            case "br" -> {
                if (preformatted) {
                    out.verbatim("\n", style);
                } else {
                    out.lineBreak();
                }
            }
            case "hr" -> out.rule();
            case "img" -> picture(element, css, style);
            case "h1", "h2", "h3", "h4", "h5", "h6" -> {
                out.next(Block.Kind.HEADING, tag.charAt(1) - '0', "");
                children(element, style, depth);
                out.close();
            }
            case "ul", "ol" -> {
                out.end();
                int first = 1;
                try {
                    first = element.hasAttr("start") ? Integer.parseInt(element.attr("start").strip()) : 1;
                } catch (NumberFormatException e) {
                    // The list counts from one.
                }
                lists.push(new int[] {tag.equals("ol") ? 1 : 0, first});
                int indent = out.indent();
                out.indent(indent + 1);
                children(element, style, depth);
                out.close();
                out.indent(indent);
                lists.pop();
            }
            case "li" -> {
                int[] list = lists.peek();
                boolean loose = list == null;
                int indent = out.indent();
                if (loose) {
                    out.indent(indent + 1);
                }
                out.next(Block.Kind.ITEM, 0, loose || list[0] == 0 ? "•" : list[1]++ + ".");
                children(element, style, depth);
                out.close();
                if (loose) {
                    out.indent(indent);
                }
            }
            case "blockquote" -> {
                int quote = out.quote();
                out.quote(quote + 1);
                children(element, style, depth);
                out.quote(quote);
            }
            case "pre", "xmp", "listing", "plaintext" -> {
                out.next(Block.Kind.PREFORMATTED, 0, "");
                boolean was = preformatted;
                preformatted = true;
                children(element, style, depth);
                preformatted = was;
                out.close();
            }
            case "tr" -> row(element, style, depth);
            case "a" -> {
                String link = Texts.link(element.attr("href"));
                Run linked = link.isEmpty() ? style : new Run("", style.bold(), style.italic(), style.code(),
                        style.struck(), false, link, Texts.goesTo(element.text(), link), "");
                boolean block = AS_BLOCK.matcher(css).find();
                if (block) {
                    out.end();
                }
                children(element, linked, depth);
                if (block) {
                    out.end();
                }
            }
            case "b", "strong" -> children(element, with(style, true, style.italic(), style.code(), style.struck()),
                    depth);
            case "i", "em", "cite", "var", "dfn" -> children(element,
                    with(style, style.bold(), true, style.code(), style.struck()), depth);
            case "code", "tt", "kbd", "samp" -> children(element,
                    with(style, style.bold(), style.italic(), true, style.struck()), depth);
            case "s", "strike", "del" -> children(element,
                    with(style, style.bold(), style.italic(), style.code(), true), depth);
            default -> {
                boolean block = BLOCKS.contains(tag) || (!css.isEmpty() && AS_BLOCK.matcher(css).find());
                if (block) {
                    out.end();
                }
                children(element, tag.equals("th") ? with(style, true, style.italic(), style.code(), style.struck())
                        : style, depth);
                if (block) {
                    out.end();
                }
            }
        }
    }

    private static Run with(Run style, boolean bold, boolean italic, boolean code, boolean struck) {
        return new Run("", bold, italic, code, struck, false, style.link(), style.goesTo(), "");
    }

    /** What an element's own style says of weight, slant and striking, over what it inherits. */
    private static Run styled(Run inherited, String css) {
        if (css.isEmpty()) {
            return inherited;
        }
        boolean bold = inherited.bold();
        boolean italic = inherited.italic();
        Matcher weight = BOLD.matcher(css);
        if (weight.find()) {
            String value = weight.group(1);
            bold = value.equals("bold") || value.equals("bolder")
                    || (Character.isDigit(value.charAt(0)) && value.charAt(0) >= '6');
        }
        Matcher slant = ITALIC.matcher(css);
        if (slant.find()) {
            italic = !slant.group(1).equals("normal");
        }
        boolean struck = inherited.struck() || STRUCK.matcher(css).find();
        return bold == inherited.bold() && italic == inherited.italic() && struck == inherited.struck() ? inherited
                : with(inherited, bold, italic, inherited.code(), struck);
    }

    /**
     * A picture's place. One the message carries itself, and one a station may ask a server for, has
     * a place and a name. A picture declared as a pixel is there to report the reading and is
     * recorded as tracking, with no place; one with a single tiny side is a spacer or a hairline
     * and is dropped. One that cannot be asked for safely has a place only when it is described or
     * is a link, since otherwise it is decoration.
     */
    private void picture(Element element, String css, Run style) {
        String source = element.attr("src").strip();
        int width = PictureRules.declared(element, css, "width");
        int height = PictureRules.declared(element, css, "height");
        boolean sliver = PictureRules.tiny(width) || PictureRules.tiny(height) || TINY.matcher(css).find();
        String lower = source.toLowerCase(Locale.ROOT);
        String description = element.attr("alt").strip();
        if (lower.startsWith("cid:") || lower.startsWith("data:")) {
            if (!sliver) {
                out.picture(description, style, pictures.add(Picture.Source.INSIDE, source, width, height, ""));
            }
            return;
        }
        if (source.isEmpty()) {
            return;
        }
        if (PictureRules.tiny(width) && PictureRules.tiny(height)) {
            pictures.add(Picture.Source.TRACKING, "", width, height, "it is declared " + width + " by " + height);
            return;
        }
        if (sliver) {
            return;
        }
        String refused = PictureRules.refused(source);
        if (!refused.isEmpty()) {
            pictures.add(Picture.Source.REFUSED, "", width, height, refused);
            if (!description.isEmpty() || !style.link().isEmpty()) {
                out.picture(description, style, "");
            }
            return;
        }
        if (PictureRules.countsOpenings(source)) {
            pictures.add(Picture.Source.TRACKING, "", width, height, "its address counts the opening of a message");
            return;
        }
        out.picture(description, style, pictures.add(Picture.Source.REMOTE, source, width, height, ""));
    }

    /**
     * Records the pictures of a part of the page that is not shown. A picture on a server that a
     * reader is never shown has one use, which is to be asked for.
     */
    private void hiddenPictures(Element element) {
        for (Element picture : element.select("img[src]")) {
            if (picture.attr("src").strip().toLowerCase(Locale.ROOT).startsWith("http")) {
                pictures.add(Picture.Source.TRACKING, "", PictureRules.UNDECLARED, PictureRules.UNDECLARED,
                        "it is hidden");
            }
        }
    }

    /**
     * A table row. Each cell is read on its own. When every cell that has anything is one short line,
     * the row is a row of a real table (a label and its value, a line of an order) and is kept as
     * one line; otherwise the table is layout, and its cells follow one another.
     */
    private void row(Element row, Run style, int depth) {
        out.end();
        List<List<Block>> cells = new ArrayList<>();
        boolean oneLine = true;
        int length = 0;
        for (Element cell : row.children()) {
            if (out.full()) {
                break;
            }
            String tag = cell.normalName();
            String css = cell.attr("style").toLowerCase(Locale.ROOT);
            if (LEFT_OUT.contains(tag) || hidden(cell, css)) {
                hiddenPictures(cell);
                continue;
            }
            BlockWriter part = out.part();
            HtmlBlocks reader = new HtmlBlocks(part, hidden, pictures);
            reader.lists.addAll(lists);
            Run cellStyle = styled(style, css);
            reader.children(cell, tag.equals("th") ? with(cellStyle, true, cellStyle.italic(), cellStyle.code(),
                    cellStyle.struck()) : cellStyle, depth);
            List<Block> blocks = part.blocks();
            out.took(part);
            if (blocks.isEmpty()) {
                continue;
            }
            cells.add(blocks);
            String text = blocks.getFirst().text();
            oneLine &= blocks.size() == 1 && blocks.getFirst().kind() == Block.Kind.PARAGRAPH
                    && text.indexOf('\n') < 0 && text.length() <= SHORT_CELL;
            length += text.length();
        }
        if (cells.size() >= 2 && oneLine && length <= LONGEST_ROW) {
            List<Run> runs = new ArrayList<>();
            for (List<Block> cell : cells) {
                if (!runs.isEmpty()) {
                    runs.add(Run.of("  ·  "));
                }
                runs.addAll(cell.getFirst().runs());
            }
            Block first = cells.getFirst().getFirst();
            out.add(new Block(Block.Kind.PARAGRAPH, 0, "", first.quote(), first.indent(), runs));
        } else {
            for (List<Block> cell : cells) {
                for (Block block : cell) {
                    out.add(block);
                }
            }
        }
    }
}
