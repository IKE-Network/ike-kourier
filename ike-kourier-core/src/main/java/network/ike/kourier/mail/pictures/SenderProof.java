package network.ike.kourier.mail.pictures;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Whether a message is proven to be from the sender its From line names.
 *
 * <p>The From line of a message is whatever its sender wrote. The owner's mail service checks it
 * when the message arrives, and writes what it found in Authentication-Results headers under its
 * own name. A sender can write such headers too, under any other name, so only the findings under
 * the mail service's name count, and that name is a thing a station must know.
 *
 * <p>A sender is proven when the mail service found that the message passes its sender's policy
 * (DMARC), or that it carries a valid signature (DKIM) of the sender's own domain.
 */
public final class SenderProof {

    private static final Pattern NAME = Pattern.compile("[a-z0-9-]+(?:\\.[a-z0-9-]+)+");
    private static final Pattern COMMENT = Pattern.compile("\\([^()]*\\)");
    private static final Pattern POLICY_PASSED = Pattern.compile("^dmarc\\s*=\\s*pass\\b");
    private static final Pattern SIGNATURE_PASSED = Pattern.compile("^dkim\\s*=\\s*pass\\b");
    private static final Pattern POLICY_DOMAIN = Pattern.compile("\\bheader\\.from\\s*=\\s*([a-z0-9.-]+)");
    private static final Pattern SIGNATURE_DOMAIN = Pattern.compile("\\bheader\\.d\\s*=\\s*([a-z0-9.-]+)");

    private SenderProof() {
    }

    /**
     * The name the topmost findings of a message were written under, as the name of a mail service:
     * the name itself, less its first label when it has three or more, since a service writes its
     * findings under several names of one domain.
     *
     * @param results the Authentication-Results headers of a message, one to a line, topmost first
     * @return the service's name, or empty when the message has no findings
     */
    public static Optional<String> signer(String results) {
        for (String line : results.split("\n")) {
            Optional<String> name = name(line);
            if (name.isPresent()) {
                String[] labels = name.get().split("\\.");
                return Optional.of(labels.length >= 3 ? name.get().substring(labels[0].length() + 1) : name.get());
            }
        }
        return Optional.empty();
    }

    /**
     * Whether the mail service found the message to be from its sender.
     *
     * @param results the Authentication-Results headers of a message, one to a line
     * @param signer  the mail service's name, as {@link #signer(String)} gives it
     * @param address the mail address the From line names
     * @return whether the sender is proven
     */
    public static boolean proven(String results, String signer, String address) {
        int at = address.lastIndexOf('@');
        if (at < 1 || signer.isEmpty()) {
            return false;
        }
        String domain = address.substring(at + 1).strip().toLowerCase(Locale.ROOT);
        for (String line : results.split("\n")) {
            Optional<String> name = name(line);
            if (name.isEmpty() || !(name.get().equals(signer) || name.get().endsWith("." + signer))) {
                continue;
            }
            String findings = COMMENT.matcher(line.substring(line.indexOf(';') + 1)).replaceAll(" ")
                    .toLowerCase(Locale.ROOT);
            for (String finding : findings.split(";")) {
                String one = finding.strip();
                if (POLICY_PASSED.matcher(one).find()) {
                    Matcher of = POLICY_DOMAIN.matcher(one);
                    if (!of.find() || same(of.group(1), domain)) {
                        return true;
                    }
                } else if (SIGNATURE_PASSED.matcher(one).find()) {
                    Matcher of = SIGNATURE_DOMAIN.matcher(one);
                    if (of.find() && same(of.group(1), domain)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** The name a header's findings are written under: what stands before its first semicolon. */
    private static Optional<String> name(String line) {
        int end = line.indexOf(';');
        if (end < 1) {
            return Optional.empty();
        }
        String[] words = line.substring(0, end).strip().toLowerCase(Locale.ROOT).split("\\s+");
        return NAME.matcher(words[0]).matches() ? Optional.of(words[0]) : Optional.empty();
    }

    /** Whether two domains are one, or one is a part of the other. */
    private static boolean same(String one, String other) {
        if (!one.contains(".") || !other.contains(".")) {
            return false;
        }
        return one.equals(other) || one.endsWith("." + other) || other.endsWith("." + one);
    }
}
