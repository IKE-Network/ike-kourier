package network.ike.kourier.mail.reading;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * A mail message as a person reads it.
 *
 * <p>A message that was sent in two forms, designed and plain, is given in both: the two are the
 * sender's, and a person may look at either. When it was sent in one form, {@code formatted} and
 * {@code plain} are the same.
 *
 * @param subject         the Subject line, decoded
 * @param from            who the message says it is from
 * @param to              who it is to
 * @param cc              who it is copied to
 * @param replyTo         who a reply goes to, when the message names someone
 * @param sent            the time the message says it was sent, when it says
 * @param mailingList     the mailing list the message came through, by its name or else its
 *                        identifier; empty when it came through none
 * @param formatted       the body as the sender designed it
 * @param plain           the body as plain text
 * @param twoForms        whether the sender gave the designed and the plain form separately
 * @param attachments     the parts that are not text
 * @param pictures    the pictures the designed body names: those the message carries, those a station may
 *                    ask a server for, and those that are never asked for
 */
public record MailReading(String subject, List<Correspondent> from, List<Correspondent> to, List<Correspondent> cc,
                          List<Correspondent> replyTo, Optional<Instant> sent, String mailingList, Body formatted,
                          Body plain, boolean twoForms, List<Attachment> attachments, List<Picture> pictures) {

    /**
     * Checks the values and copies the lists.
     *
     * @param subject          the subject
     * @param from             from
     * @param to               to
     * @param cc               copied to
     * @param replyTo          reply to
     * @param sent             sent time
     * @param mailingList      mailing list
     * @param formatted        the designed body
     * @param plain            the plain body
     * @param twoForms         whether the two differ
     * @param attachments      the attachments
     * @param pictures    the pictures
     */
    public MailReading {
        Objects.requireNonNull(subject, "subject");
        from = List.copyOf(from);
        to = List.copyOf(to);
        cc = List.copyOf(cc);
        replyTo = List.copyOf(replyTo);
        Objects.requireNonNull(sent, "sent");
        Objects.requireNonNull(mailingList, "mailingList");
        Objects.requireNonNull(formatted, "formatted");
        Objects.requireNonNull(plain, "plain");
        attachments = List.copyOf(attachments);
        pictures = List.copyOf(pictures);
    }

    /**
     * The pictures of one kind.
     *
     * @param source the kind
     * @return the pictures of that kind, in the order the body names them
     */
    public List<Picture> pictures(Picture.Source source) {
        return pictures.stream().filter(picture -> picture.source() == source).toList();
    }

    /**
     * What stands in for a message that could not be read: one paragraph that says why.
     *
     * @param subject the subject, as far as it is known
     * @param why     why the message could not be read
     * @return the reading
     */
    public static MailReading unreadable(String subject, String why) {
        Body body = new Body(List.of(Block.paragraph(why)), false);
        return new MailReading(subject, List.of(), List.of(), List.of(), List.of(), Optional.empty(), "", body, body,
                false, List.of(), List.of());
    }
}
