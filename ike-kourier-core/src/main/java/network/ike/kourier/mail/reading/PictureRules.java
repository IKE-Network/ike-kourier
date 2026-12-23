package network.ike.kourier.mail.reading;

import org.jsoup.nodes.Element;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The tests that tell a picture worth asking for from one that is there to report a reading, and
 * from one that cannot be asked for safely.
 *
 * <p>Most tracking pictures give themselves away in the message: they declare a size of a pixel, or
 * they are hidden. Those tests need no list. The list of addresses here is short and is a second
 * line: the addresses at which widely used sending services count the opening of a message. A
 * tracking picture that passes all of these is still caught when a station fetches it, by being a
 * speck.
 */
final class PictureRules {

    /** A side for which the message declares no pixel count. */
    static final int UNDECLARED = -1;

    private static final Pattern PIXELS = Pattern.compile("^\\s*(\\d{1,6})(?:\\.\\d+)?\\s*(?:px)?\\s*$");
    private static final Pattern ADDRESS = Pattern.compile("^https://(?:[^@/?#]*@)?([^/?#:]+)(?::\\d+)?([^?#]*)",
            Pattern.CASE_INSENSITIVE);

    /** A place where a sending service counts openings: a host, or the end of one, and a path. */
    private record Counter(String host, Pattern path) {
        private boolean counts(String atHost, String atPath) {
            boolean hostFits = host.isEmpty() || atHost.equals(host) || atHost.endsWith("." + host);
            return hostFits && (path == null || path.matcher(atPath).find());
        }
    }

    private static final List<Counter> COUNTERS = List.of(
            counter("list-manage.com", "^/track/open\\.php$"),
            counter("mandrillapp.com", "^/track/open\\.php$"),
            counter("", "^/wf/open$"),
            counter("awstrack.me", "^/I0/"),
            counter("rs6.net", "^/on\\.jsp$"),
            counter("", "/o\\.gif$"),
            counter("", "/open\\.aspx$"),
            counter("mailtrack.io", "^/trace/"),
            counter("r.superhuman.com", null),
            counter("t.yesware.com", null),
            counter("mailfoogae.appspot.com", null),
            counter("google-analytics.com", "^/(?:g/)?(?:collect|__utm\\.gif)$"),
            counter("", "/__ptq\\.gif$"),
            counter("pstmrk.it", "^/open"),
            counter("mjt.lu", "^/oo/"),
            counter("", "^/tr/op/"),
            counter("", "^/e/o/"),
            counter("emltrk.com", null));

    private PictureRules() {
    }

    private static Counter counter(String host, String path) {
        return new Counter(host, path == null ? null : Pattern.compile(path));
    }

    /**
     * The pixel count a message declares for one side of a picture, by attribute or by its own style.
     *
     * @param picture the picture's element
     * @param css     the element's style, in lower case
     * @param side    {@code width} or {@code height}
     * @return the pixel count, or {@link #UNDECLARED} when none is declared in pixels
     */
    static int declared(Element picture, String css, String side) {
        Matcher attribute = PIXELS.matcher(picture.attr(side));
        if (attribute.matches()) {
            return Integer.parseInt(attribute.group(1));
        }
        Matcher style = Pattern.compile("(?:^|;)\\s*" + side + "\\s*:\\s*(\\d{1,6})(?:\\.\\d+)?px\\s*(?:!|;|$)")
                .matcher(css);
        return style.find() ? Integer.parseInt(style.group(1)) : UNDECLARED;
    }

    /**
     * Whether a declared side is no more than two pixels.
     *
     * @param side the declared pixel count, or {@link #UNDECLARED}
     * @return whether it is declared and tiny
     */
    static boolean tiny(int side) {
        return side != UNDECLARED && side <= 2;
    }

    /**
     * Why a picture's address is not one a station may ask.
     *
     * @param address the address as the message gives it
     * @return the reason, or the empty string when the address may be asked
     */
    static String refused(String address) {
        String lower = address.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://")) {
            return "its address is not an encrypted one";
        }
        if (!lower.startsWith("https://")) {
            return "its address is not a web address";
        }
        if (address.length() > 4_000 || !ADDRESS.matcher(address).find()
                || address.chars().anyMatch(c -> c <= ' ' || c == '"' || c == '<' || c == '>' || c == '\\')) {
            return "its address cannot be read";
        }
        return "";
    }

    /**
     * Whether an address is one at which a sending service counts the opening of a message.
     *
     * @param address an {@code https} address
     * @return whether it is a known counter of openings
     */
    static boolean countsOpenings(String address) {
        Matcher parts = ADDRESS.matcher(address);
        if (!parts.find()) {
            return false;
        }
        String host = parts.group(1).toLowerCase(Locale.ROOT);
        String path = parts.group(2);
        for (Counter counter : COUNTERS) {
            if (counter.counts(host, path)) {
                return true;
            }
        }
        return false;
    }
}
