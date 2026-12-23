package network.ike.kourier.mail.reading;

import jakarta.mail.MessagingException;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.ContentType;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import jakarta.mail.internet.MimeUtility;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.net.URLDecoder;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Properties;

/**
 * Reads a mail message, as the mail store returned it, into what a person reads.
 *
 * <p>The message's parts are followed in order. Of two forms of the same text, the designed one
 * and the plain one, both are kept. A message sent inside the message is read too, as quoted
 * text under its own headers. Every other part is an attachment: it is named and measured, and
 * its content is never interpreted. Reading never fails: a message, or a part of one, that cannot
 * be read is said to be so in the reading.
 */
public final class MailReader {

    /** How deep in parts inside parts the reader goes. */
    private static final int MAXIMUM_DEPTH = 12;

    /** How many messages inside messages are read; a deeper one is an attachment. */
    private static final int MOST_MESSAGES_INSIDE = 3;

    private static final Session SESSION = Session.getInstance(new Properties());

    private MailReader() {
    }

    /**
     * Reads a message.
     *
     * @param message the message's bytes, as the mail store returned them
     * @return the reading
     */
    public static MailReading read(byte[] message) {
        try {
            MimeMessage mime = new MimeMessage(SESSION, new ByteArrayInputStream(message));
            Carried carried = new Carried();
            Parts parts = new Parts(carried);
            part(mime, 0, 0, 0, parts);
            Body formatted = body(parts.formatted, parts.formattedCut);
            Body plain = body(parts.plain, parts.plainCut);
            if (formatted.blocks().isEmpty()) {
                formatted = plain;
            } else if (plain.blocks().isEmpty()) {
                plain = formatted;
            }
            return new MailReading(header(mime, "Subject"), addresses(mime, "From"), addresses(mime, "To"),
                    addresses(mime, "Cc"), addresses(mime, "Reply-To"), sent(mime), mailingList(mime), formatted,
                    plain, parts.twoForms && !formatted.equals(plain), parts.attachments,
                    carried.resolve(parts.pictures));
        } catch (MessagingException | RuntimeException e) {
            return MailReading.unreadable("", "The message could not be read: " + e.getMessage());
        }
    }

    /** What the parts read so far have given. */
    private static final class Parts {
        private final List<Block> formatted = new ArrayList<>();
        private final List<Block> plain = new ArrayList<>();
        private final List<Attachment> attachments = new ArrayList<>();
        private boolean formattedCut;
        private boolean plainCut;
        private final List<Picture> pictures = new ArrayList<>();
        private final Carried carried;
        private boolean twoForms;

        private Parts(Carried carried) {
            this.carried = carried;
        }

        private void both(List<Block> blocks, boolean cut) {
            formatted.addAll(blocks);
            plain.addAll(blocks);
            formattedCut |= cut;
            plainCut |= cut;
        }

        private boolean empty() {
            return formatted.isEmpty() && plain.isEmpty();
        }
    }

    /**
     * The pictures a message carries inside itself, by the name its body refers to them with, and the
     * numbering of the pictures its bodies name.
     */
    private static final class Carried {
        private static final int MOST_BYTES_EACH = 5_000_000;
        private static final long MOST_BYTES = 30_000_000L;

        private final Map<String, byte[]> byContentId = new HashMap<>();
        private final int[] numbering = new int[1];
        private long kept;

        /** Keeps a picture part that has a content identifier, when it and the whole are of a size to keep. */
        private void keep(Part part, String type) {
            if (!type.startsWith("image/")) {
                return;
            }
            try {
                String[] ids = part.getHeader("Content-ID");
                if (ids == null || ids.length == 0) {
                    return;
                }
                String id = ids[0].strip();
                if (id.startsWith("<") && id.endsWith(">")) {
                    id = id.substring(1, id.length() - 1);
                }
                byte[] bytes;
                try (InputStream in = part.getInputStream()) {
                    bytes = in.readNBytes(MOST_BYTES_EACH + 1);
                }
                if (!id.isEmpty() && bytes.length <= MOST_BYTES_EACH && kept + bytes.length <= MOST_BYTES) {
                    kept += bytes.length;
                    byContentId.putIfAbsent(id, bytes);
                }
            } catch (MessagingException | IOException | RuntimeException e) {
                // A picture that cannot be read is one the message does not carry.
            }
        }

        /** Gives each picture the body takes from the message its bytes, or says why it has none. */
        private List<Picture> resolve(List<Picture> named) {
            List<Picture> resolved = new ArrayList<>();
            for (Picture picture : named) {
                if (picture.source() != Picture.Source.INSIDE) {
                    resolved.add(picture);
                    continue;
                }
                byte[] bytes = bytes(picture.address());
                if (bytes == null) {
                    resolved.add(picture.refused("the message does not carry it"));
                    continue;
                }
                Optional<PictureFile> file = PictureFile.of(bytes);
                if (file.isEmpty() || !file.get().drawable()) {
                    resolved.add(picture.refused("it is not a picture that can be shown"));
                } else if (file.get().speck()) {
                    // A speck shows nothing; it is carried, so it reports nothing either.
                    resolved.add(picture.refused("it is too small to show anything"));
                } else {
                    resolved.add(picture.carrying(bytes));
                }
            }
            return resolved;
        }

        private byte[] bytes(String reference) {
            String lower = reference.toLowerCase(Locale.ROOT);
            try {
                if (lower.startsWith("cid:")) {
                    return byContentId.get(URLDecoder.decode(reference.substring(4), StandardCharsets.UTF_8));
                }
                int comma = reference.indexOf(',');
                if (lower.startsWith("data:image/") && comma > 0 && lower.substring(0, comma).endsWith(";base64")
                        && reference.length() <= MOST_BYTES_EACH * 4 / 3 + 100) {
                    byte[] bytes = Base64.getMimeDecoder().decode(reference.substring(comma + 1));
                    if (kept + bytes.length <= MOST_BYTES) {
                        kept += bytes.length;
                        return bytes;
                    }
                }
            } catch (RuntimeException e) {
                // A reference that cannot be read is one the message does not carry.
            }
            return null;
        }
    }

    private static Body body(List<Block> blocks, boolean cut) {
        List<Block> kept = new ArrayList<>();
        int length = 0;
        boolean truncated = cut;
        for (Block block : blocks) {
            int size = block.text().length();
            if ((!kept.isEmpty() && length + size > Body.LIMIT) || kept.size() >= BlockWriter.MOST_BLOCKS) {
                truncated = true;
                break;
            }
            kept.add(block);
            length += size;
        }
        return new Body(kept, truncated);
    }

    /** Reads a part; one that cannot be read is listed as an attachment and the reading goes on. */
    private static void part(Part part, int depth, int quote, int inside, Parts into) {
        try {
            read(part, depth, quote, inside, into);
        } catch (MessagingException | IOException | RuntimeException e) {
            attachment(part, type(part), into);
        }
    }

    private static void read(Part part, int depth, int quote, int inside, Parts into)
            throws MessagingException, IOException {
        String type = type(part);
        boolean attached = Part.ATTACHMENT.equalsIgnoreCase(disposition(part));
        if (depth > MAXIMUM_DEPTH) {
            attachment(part, type, into);
        } else if (type.startsWith("multipart/")) {
            MimeMultipart multipart = new MimeMultipart(part.getDataHandler().getDataSource());
            switch (type) {
                case "multipart/alternative" -> alternative(multipart, depth, quote, inside, into);
                case "multipart/related" -> related(multipart, depth, quote, inside, into);
                case "multipart/signed" -> {
                    for (int i = 0; i < multipart.getCount(); i++) {
                        if (i == 0) {
                            part(multipart.getBodyPart(i), depth + 1, quote, inside, into);
                        } else {
                            attachment(multipart.getBodyPart(i), type(multipart.getBodyPart(i)), into);
                        }
                    }
                }
                default -> {
                    for (int i = 0; i < multipart.getCount(); i++) {
                        part(multipart.getBodyPart(i), depth + 1, quote, inside, into);
                    }
                }
            }
        } else if (type.equals("message/rfc822") && inside < MOST_MESSAGES_INSIDE) {
            messageInside(part, depth, quote, inside, into);
        } else if (attached) {
            attachment(part, type, into);
        } else if (type.equals("text/plain")) {
            ContentType content = contentType(part);
            boolean flowed = content != null && "flowed".equalsIgnoreCase(content.getParameter("format"));
            boolean deleteSpaces = content != null && "yes".equalsIgnoreCase(content.getParameter("delsp"));
            PlainBlocks.Result read = PlainBlocks.read(text(part), flowed, deleteSpaces, quote, Body.LIMIT);
            into.both(read.blocks(), read.truncated());
        } else if (type.equals("text/html")) {
            HtmlBlocks.Result read = HtmlBlocks.read(page(part), quote, Body.LIMIT, into.carried.numbering);
            into.both(read.blocks(), read.truncated());
            into.pictures.addAll(read.pictures());
        } else if (type.equals("message/delivery-status") || type.equals("message/disposition-notification")
                || type.equals("text/rfc822-headers")) {
            String report = text(part).strip();
            if (!report.isEmpty()) {
                String kept = report.length() > Body.LIMIT ? report.substring(0, Body.LIMIT) : report;
                into.both(List.of(new Block(Block.Kind.PREFORMATTED, 0, "", quote, 0, List.of(Run.of(kept)))),
                        kept.length() < report.length());
            }
        } else if (!type.equals("text/x-amp-html")) {
            into.carried.keep(part, type);
            attachment(part, type, into);
        }
    }

    /**
     * The same text in several forms, the plainest first. The last form this reader can read is the
     * designed one; the plain one is the text/plain form. A form that gives nothing is passed over.
     */
    private static void alternative(MimeMultipart forms, int depth, int quote, int inside, Parts into)
            throws MessagingException, IOException {
        Parts designed = null;
        Parts plain = null;
        for (int i = 0; i < forms.getCount(); i++) {
            Part form = forms.getBodyPart(i);
            Parts read = new Parts(into.carried);
            part(form, depth + 1, quote, inside, read);
            into.attachments.addAll(read.attachments);
            if (read.empty()) {
                continue;
            }
            if (!type(form).equals("text/plain")) {
                designed = read;
            } else if (plain == null) {
                plain = read;
            }
        }
        Parts first = designed != null ? designed : plain;
        Parts second = plain != null ? plain : designed;
        if (first == null) {
            return;
        }
        into.formatted.addAll(first.formatted);
        into.formattedCut |= first.formattedCut;
        into.plain.addAll(second.plain);
        into.plainCut |= second.plainCut;
        into.pictures.addAll(first.pictures);
        into.twoForms |= (designed != null && plain != null) || first.twoForms || second.twoForms;
    }

    /**
     * A body with the pictures it shows. The first part is the body. A picture the body refers to is
     * not listed as an attachment: its place in the body stands for it.
     */
    private static void related(MimeMultipart parts, int depth, int quote, int inside, Parts into)
            throws MessagingException, IOException {
        for (int i = 0; i < parts.getCount(); i++) {
            Part one = parts.getBodyPart(i);
            boolean shown = i > 0 && type(one).startsWith("image/") && one.getHeader("Content-ID") != null
                    && !Part.ATTACHMENT.equalsIgnoreCase(disposition(one));
            if (shown) {
                into.carried.keep(one, type(one));
            } else {
                part(one, depth + 1, quote, inside, into);
            }
        }
    }

    /** A message sent inside the message: a rule, its headers, and its body as quoted text. */
    private static void messageInside(Part part, int depth, int quote, int inside, Parts into)
            throws MessagingException, IOException {
        MimeMessage message;
        try (InputStream in = part.getInputStream()) {
            message = new MimeMessage(SESSION, in);
        }
        List<Run> headers = new ArrayList<>();
        for (String name : List.of("From", "To", "Cc", "Date", "Subject")) {
            String value = header(message, name);
            if (!value.isEmpty()) {
                if (!headers.isEmpty()) {
                    headers.add(Run.of("\n"));
                }
                headers.add(new Run(name + ": ", true, false, false, false, false, "", "", ""));
                headers.add(Run.of(Texts.clean(value)));
            }
        }
        List<Block> opening = new ArrayList<>();
        opening.add(new Block(Block.Kind.RULE, 0, "", quote, 0, List.of()));
        if (!headers.isEmpty()) {
            opening.add(new Block(Block.Kind.PARAGRAPH, 0, "", quote, 0, headers));
        }
        into.both(opening, false);
        part(message, depth + 1, quote + 1, inside + 1, into);
    }

    private static void attachment(Part part, String type, Parts into) {
        String name = "";
        long bytes = 0;
        try {
            String file = part.getFileName();
            name = file == null ? "" : Texts.clean(decoded(file)).strip();
        } catch (MessagingException | RuntimeException e) {
            // The attachment is listed without a name.
        }
        try (InputStream in = part.getInputStream()) {
            bytes = in.transferTo(java.io.OutputStream.nullOutputStream());
        } catch (MessagingException | IOException | RuntimeException e) {
            // The attachment is listed without a size.
        }
        into.attachments.add(new Attachment(name, type, bytes));
    }

    private static String type(Part part) {
        ContentType type = contentType(part);
        return type == null ? "text/plain" : type.getBaseType().toLowerCase(Locale.ROOT);
    }

    private static ContentType contentType(Part part) {
        try {
            return new ContentType(part.getContentType());
        } catch (MessagingException | RuntimeException e) {
            return null;
        }
    }

    private static String disposition(Part part) {
        try {
            return part.getDisposition();
        } catch (MessagingException | RuntimeException e) {
            return null;
        }
    }

    private static Charset charset(Part part) {
        ContentType type = contentType(part);
        String named = type == null ? null : type.getParameter("charset");
        if (named != null) {
            try {
                return Charset.forName(MimeUtility.javaCharset(named));
            } catch (RuntimeException e) {
                // An unknown charset is read as if none was named.
            }
        }
        return null;
    }

    private static String text(Part part) throws MessagingException, IOException {
        Charset charset = charset(part);
        try (InputStream in = part.getInputStream()) {
            return new String(in.readAllBytes(), charset == null ? StandardCharsets.UTF_8 : charset);
        }
    }

    /** The HTML part parsed; when its header names no charset, the page's own declaration is used. */
    private static Document page(Part part) throws MessagingException, IOException {
        Charset charset = charset(part);
        try (InputStream in = part.getInputStream()) {
            return Jsoup.parse(in, charset == null ? null : charset.name(), "");
        }
    }

    private static String header(MimeMessage message, String name) {
        try {
            String value = message.getHeader(name, ", ");
            return value == null ? "" : Texts.clean(decoded(value)).replaceAll("\\s+", " ").strip();
        } catch (MessagingException | RuntimeException e) {
            return "";
        }
    }

    private static String decoded(String value) {
        String unfolded = MimeUtility.unfold(value);
        try {
            return MimeUtility.decodeText(unfolded);
        } catch (IOException | RuntimeException e) {
            return unfolded;
        }
    }

    private static List<Correspondent> addresses(MimeMessage message, String name) {
        String value;
        try {
            value = message.getHeader(name, ", ");
        } catch (MessagingException | RuntimeException e) {
            return List.of();
        }
        if (value == null || value.isBlank()) {
            return List.of();
        }
        List<Correspondent> read = new ArrayList<>();
        try {
            for (InternetAddress address : InternetAddress.parseHeader(value, false)) {
                add(address, read);
            }
        } catch (AddressException | RuntimeException e) {
            read.clear();
        }
        if (read.isEmpty()) {
            read.add(new Correspondent("", Texts.clean(decoded(value)).replaceAll("\\s+", " ").strip()));
        }
        return read;
    }

    private static void add(InternetAddress address, List<Correspondent> into) throws AddressException {
        if (address.isGroup()) {
            InternetAddress[] members = address.getGroup(false);
            for (InternetAddress member : members == null ? new InternetAddress[0] : members) {
                add(member, into);
            }
            return;
        }
        String personal = address.getPersonal();
        String mailbox = address.getAddress();
        into.add(new Correspondent(personal == null ? "" : Texts.clean(personal).replaceAll("\\s+", " ").strip(),
                mailbox == null ? "" : mailbox.strip()));
    }

    private static Optional<Instant> sent(MimeMessage message) {
        try {
            Date sent = message.getSentDate();
            return sent == null ? Optional.empty() : Optional.of(sent.toInstant());
        } catch (MessagingException | RuntimeException e) {
            return Optional.empty();
        }
    }

    /** The mailing list of a List-Id header: its name when it gives one, otherwise its identifier. */
    private static String mailingList(MimeMessage message) {
        String list = header(message, "List-Id");
        int open = list.lastIndexOf('<');
        int close = list.lastIndexOf('>');
        if (open < 0 || close < open) {
            return list;
        }
        String name = list.substring(0, open).strip();
        if (name.length() > 1 && name.startsWith("\"") && name.endsWith("\"")) {
            name = name.substring(1, name.length() - 1).strip();
        }
        return name.isEmpty() ? list.substring(open + 1, close).strip() : name;
    }
}
