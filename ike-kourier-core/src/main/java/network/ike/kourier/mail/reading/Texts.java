package network.ike.kourier.mail.reading;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** What the readers of both forms of a body do with text and with links. */
final class Texts {

    private static final Pattern NAMED_HOST = Pattern.compile(
            "^(?:https?://)?(?:[^@/\\s]+@)?((?:[a-z0-9-]+\\.)+[a-z]{2,})(?:[:/?#]\\S*)?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern LINK_HOST = Pattern.compile("^https?://(?:[^@/?#]*@)?([^/?#:]+)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern MAIL_ADDRESS = Pattern.compile("^[^@\\s<>]+@[^@\\s<>]+\\.[^@\\s<>]+$");

    private Texts() {
    }

    /**
     * Takes out of text the characters that draw nothing and that senders use to pad a message's
     * preview line, and makes an ordinary space of every other kind of space.
     *
     * @param text the text
     * @return the text without them
     */
    static String clean(String text) {
        StringBuilder clean = null;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            char to = c;
            if (c == '\u200B' || c == '\u200C' || c == '\u2060' || c == '\uFEFF' || c == '\u00AD' || c == '\u034F'
                    || (c < ' ' && c != '\n' && c != '\r' && c != '\t' && c != '\f')) {
                to = 0;
            } else if (c == '\u00A0' || c == '\u2007' || c == '\u202F' || (c >= '\u2000' && c <= '\u200A')
                    || c == '\u3000') {
                to = ' ';
            }
            if (to != c && clean == null) {
                clean = new StringBuilder(text.length()).append(text, 0, i);
            }
            if (clean != null && to != 0) {
                clean.append(to);
            }
        }
        return clean == null ? text : clean.toString();
    }

    /**
     * The address a link may carry: one with an {@code http}, {@code https} or {@code mailto} scheme.
     * Any other address (a script, a file, a part of the message) is no link.
     *
     * @param address the address as the message wrote it
     * @return the address, or empty when it is not one of those
     */
    static String link(String address) {
        String link = address.replaceAll("[\\s\\p{Cntrl}]", "");
        String lower = link.toLowerCase(Locale.ROOT);
        boolean known = lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("mailto:");
        return known && link.length() <= 4_000 && link.length() > lower.indexOf(':') + 1 ? link : "";
    }

    /**
     * The host a link goes to, in lower case.
     *
     * @param link an {@code http} or {@code https} address
     * @return the host, or empty when none can be read
     */
    static String host(String link) {
        Matcher host = LINK_HOST.matcher(link);
        return host.find() ? host.group(1).toLowerCase(Locale.ROOT) : "";
    }

    /**
     * Where a link goes, when its text names somewhere else: the text of a link may read as one web
     * address or mail address while the link goes to another.
     *
     * @param shown the link's text
     * @param link  the link's address
     * @return the host or mail address the link goes to, or empty when the text names none or the
     *         same one
     */
    static String goesTo(String shown, String link) {
        String text = clean(shown).strip();
        String lower = link.toLowerCase(Locale.ROOT);
        if (lower.startsWith("mailto:")) {
            String address = link.substring(7);
            int query = address.indexOf('?');
            address = query < 0 ? address : address.substring(0, query);
            return MAIL_ADDRESS.matcher(text).matches() && !address.isEmpty() && !text.equalsIgnoreCase(address)
                    ? address : "";
        }
        Matcher named = NAMED_HOST.matcher(text);
        String host = host(link);
        if (!named.matches() || host.isEmpty()) {
            return "";
        }
        String one = plain(named.group(1));
        String other = plain(host);
        return one.equals(other) || one.endsWith("." + other) || other.endsWith("." + one) ? "" : host;
    }

    private static String plain(String host) {
        String lower = host.toLowerCase(Locale.ROOT);
        return lower.startsWith("www.") ? lower.substring(4) : lower;
    }
}
