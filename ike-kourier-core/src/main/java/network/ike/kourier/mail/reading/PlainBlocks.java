package network.ike.kourier.mail.reading;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the plain-text form of a message's body into blocks.
 *
 * <p>Lines with no blank line between them are one paragraph and keep their line breaks. A line that
 * starts with {@code >} is quoted text, one level for each. A line of nothing but dashes or the
 * like, and the line that sets off a signature, is a rule. A web address is a link, shown short
 * when it is long: a line of several hundred characters of address tells a reader nothing the
 * host does not.
 */
final class PlainBlocks {

    /** The longest web address that is shown whole. */
    static final int LONGEST_ADDRESS_SHOWN = 64;

    private static final Pattern ADDRESS = Pattern.compile("https?://[^\\s<>\"]+", Pattern.CASE_INSENSITIVE);
    private static final Pattern RULE = Pattern.compile("\\s*([-_=*~#])\\1{2,}\\s*");

    private PlainBlocks() {
    }

    /**
     * What reading a plain body gives.
     *
     * @param blocks    the blocks
     * @param truncated whether text was left out because the limit was reached
     */
    record Result(List<Block> blocks, boolean truncated) {
    }

    /**
     * Reads plain text.
     *
     * @param text         the text
     * @param flowed       whether the text is {@code format=flowed}: a line that ends in a space runs
     *                     on into the next
     * @param deleteSpaces whether that space is taken out where two lines are joined
     * @param quote        how deep in quoted text the body stands
     * @param limit        the most characters to keep
     * @return its blocks
     */
    static Result read(String text, boolean flowed, boolean deleteSpaces, int quote, int limit) {
        BlockWriter out = new BlockWriter(limit, quote);
        boolean runsOn = false;
        for (String raw : text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1)) {
            if (out.full()) {
                break;
            }
            int depth = 0;
            int at = 0;
            while (at < raw.length() && raw.charAt(at) == '>') {
                depth++;
                at++;
                if (at + 1 < raw.length() && raw.charAt(at) == ' ' && raw.charAt(at + 1) == '>') {
                    at++;
                }
            }
            if (at < raw.length() && raw.charAt(at) == ' ' && (depth > 0 || flowed)) {
                at++;
            }
            String line = raw.substring(at);
            boolean signature = line.equals("-- ") || line.equals("--");
            if (signature || RULE.matcher(line).matches()) {
                out.quote(quote + depth);
                out.rule();
                runsOn = false;
            } else if (line.isBlank()) {
                out.end();
                runsOn = false;
            } else {
                out.quote(quote + depth);
                if (out.hasContent() && !runsOn) {
                    out.lineBreak();
                }
                boolean soft = flowed && line.endsWith(" ");
                String words = soft && deleteSpaces ? line.substring(0, line.length() - 1) : line;
                line(out, words);
                if (soft && !deleteSpaces) {
                    out.text(" ", Run.of(""));
                }
                runsOn = soft;
            }
        }
        return new Result(out.blocks(), out.truncated());
    }

    private static void line(BlockWriter out, String line) {
        Matcher address = ADDRESS.matcher(line);
        int from = 0;
        while (address.find()) {
            String found = address.group();
            int end = found.length();
            while (end > 0 && ".,;:!?'\"*".indexOf(found.charAt(end - 1)) >= 0) {
                end--;
            }
            while (end > 0 && ")]}".indexOf(found.charAt(end - 1)) >= 0 && !opens(found, end)) {
                end--;
            }
            String link = Texts.link(found.substring(0, end));
            if (link.isEmpty()) {
                continue;
            }
            out.text(line.substring(from, address.start()), Run.of(""));
            out.text(shown(link), new Run("", false, false, false, false, false, link, "", ""));
            from = address.start() + end;
        }
        out.text(line.substring(from), Run.of(""));
    }

    /** Whether the bracket that closes an address at {@code end} was opened inside the address. */
    private static boolean opens(String address, int end) {
        char close = address.charAt(end - 1);
        char open = close == ')' ? '(' : close == ']' ? '[' : '{';
        int opened = 0;
        for (int i = 0; i < end; i++) {
            opened += address.charAt(i) == open ? 1 : address.charAt(i) == close ? -1 : 0;
        }
        return opened >= 0;
    }

    /**
     * A web address as it is shown: whole when it is short, otherwise its scheme and host.
     *
     * @param link the address
     * @return the text shown for it
     */
    static String shown(String link) {
        if (link.length() <= LONGEST_ADDRESS_SHOWN) {
            return link;
        }
        String host = Texts.host(link);
        return host.isEmpty() ? link.substring(0, LONGEST_ADDRESS_SHOWN) + "…"
                : link.substring(0, link.indexOf(':')) + "://" + host + "/…";
    }
}
