package network.ike.kourier.service.language;

import jakarta.mail.BodyPart;
import jakarta.mail.MessagingException;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.ContentType;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import jakarta.mail.internet.MimeUtility;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * The text of a mail message as a model is shown it: the Subject, From, To and Date headers,
 * then the message's text parts.
 *
 * <p>Only text is kept. A part marked as an attachment, and a part that is neither text nor a
 * container of parts, is left out and counted in one closing line; its bytes are never
 * decoded. A text/html part is used, with its tags removed, only when the message has no
 * text/plain part. The text is cut at {@link #LIMIT} characters.
 *
 * @param text      the text, at most {@link #LIMIT} characters
 * @param truncated whether the message had more text than the limit and the rest was cut
 */
public record MessageText(String text, boolean truncated) {

    /** The most characters of a message that a model is shown. */
    public static final int LIMIT = 20_000;

    private static final int MAXIMUM_DEPTH = 8;

    /**
     * Decodes a mail message for a model.
     *
     * @param message the message as the mail store returned it
     * @return the message's headers and text parts, capped at {@link #LIMIT} characters
     */
    public static MessageText of(byte[] message) {
        String text;
        try {
            text = decode(message);
        } catch (MessagingException | IOException | RuntimeException e) {
            text = new String(message, StandardCharsets.UTF_8);
        }
        return capped(text);
    }

    /**
     * Caps text that is already decoded.
     *
     * @param text the text
     * @return the text, cut at {@link #LIMIT} characters when it is longer
     */
    public static MessageText capped(String text) {
        if (text.length() <= LIMIT) {
            return new MessageText(text, false);
        }
        int end = Character.isHighSurrogate(text.charAt(LIMIT - 1)) ? LIMIT - 1 : LIMIT;
        return new MessageText(text.substring(0, end), true);
    }

    private static String decode(byte[] message) throws MessagingException, IOException {
        MimeMessage mime = new MimeMessage(Session.getInstance(new Properties()),
                new ByteArrayInputStream(message));
        List<String> plain = new ArrayList<>();
        List<String> html = new ArrayList<>();
        int[] leftOut = new int[1];
        collect(mime, plain, html, leftOut, 0);
        StringBuilder text = new StringBuilder();
        header(text, "Subject", mime.getHeader("Subject", ", "));
        header(text, "From", mime.getHeader("From", ", "));
        header(text, "To", mime.getHeader("To", ", "));
        header(text, "Date", mime.getHeader("Date", ", "));
        text.append('\n');
        List<String> bodies = plain.isEmpty() ? html : plain;
        text.append(String.join("\n\n", bodies).strip());
        if (leftOut[0] > 0) {
            text.append("\n\n[").append(leftOut[0])
                    .append(leftOut[0] == 1 ? " part that is not text was left out.]"
                            : " parts that are not text were left out.]");
        }
        return text.toString();
    }

    private static void header(StringBuilder text, String name, String value) {
        if (value != null && !value.isBlank()) {
            String decoded = MimeUtility.unfold(value);
            try {
                decoded = MimeUtility.decodeText(decoded);
            } catch (IOException e) {
                // The header is shown as it was written.
            }
            text.append(name).append(": ").append(decoded.strip()).append('\n');
        }
    }

    private static void collect(Part part, List<String> plain, List<String> html, int[] leftOut, int depth)
            throws MessagingException, IOException {
        if (Part.ATTACHMENT.equalsIgnoreCase(part.getDisposition()) || depth > MAXIMUM_DEPTH) {
            leftOut[0]++;
        } else if (part.isMimeType("multipart/*")) {
            MimeMultipart multipart = new MimeMultipart(part.getDataHandler().getDataSource());
            for (int i = 0; i < multipart.getCount(); i++) {
                BodyPart child = multipart.getBodyPart(i);
                collect(child, plain, html, leftOut, depth + 1);
            }
        } else if (part.isMimeType("text/plain")) {
            plain.add(read(part));
        } else if (part.isMimeType("text/html")) {
            html.add(read(part).replaceAll("(?is)<(script|style)[^>]*>.*?</\\1>", " ")
                    .replaceAll("(?s)<[^>]*>", " ").replaceAll("[ \\t]+", " ").strip());
        } else {
            leftOut[0]++;
        }
    }

    private static String read(Part part) throws MessagingException, IOException {
        Charset charset = StandardCharsets.UTF_8;
        try {
            String named = new ContentType(part.getContentType()).getParameter("charset");
            if (named != null) {
                charset = Charset.forName(MimeUtility.javaCharset(named));
            }
        } catch (MessagingException | RuntimeException e) {
            // An unknown or malformed charset is read as UTF-8.
        }
        try (InputStream in = part.getInputStream()) {
            return new String(in.readAllBytes(), charset);
        }
    }
}
