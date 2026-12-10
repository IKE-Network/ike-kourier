package network.ike.kourier.service.language;

import network.ike.kourier.Commit;
import network.ike.kourier.CommitBuilder;
import network.ike.kourier.ContentCrypto;
import network.ike.kourier.Ids;
import network.ike.kourier.KourierException;
import network.ike.kourier.KourierFile;
import network.ike.kourier.KourierPattern;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.KourierView;
import network.ike.kourier.MailKourier;
import network.ike.kourier.ServiceKey;
import network.ike.kourier.api.KeyVault;
import network.ike.kourier.api.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The language service of mail triage: it reads a kourier's message and asserts one mail
 * disposition with a reason a person can read.
 *
 * <h2>What it reads</h2>
 *
 * <p>The service holds a content grant. It opens the whole message with
 * {@link MailKourier#messageContent}, decodes its headers and text parts with
 * {@link MessageText}, and shows that text and the names of the seven mail dispositions to its
 * {@link DispositionModel}. The message is untrusted: its text is evidence for the
 * recommendation about that message and nothing else. It chooses no model, no address, no tool
 * and no allowed value, and whatever it says, the service writes only a disposition that is
 * one of the seven.
 *
 * <h2>What it writes</h2>
 *
 * <p>Shown a kourier with an outstanding Mail triage request on which it has made no
 * recommendation, the service writes one commit with one Recommendation on the kourier: the
 * Assert move, the operation Choose disposition, the formal system Concept selection, the mail
 * disposition the model chose as its value, and the model's reason in Grounds text, encrypted
 * with {@link ContentCrypto#encryptText} under the kourier's content key with the content
 * cipher concept. The reason is cut at {@link #REASON_LIMIT} characters. The ground class is
 * Ground not applicable, as in the golden language commit. The commit's prior commits are the
 * heads it was shown, its Read binding names the same heads, and its STAMP time is one
 * millisecond after the latest of them. The semantic's UUID is
 * {@link MailKourier#recommendationId}, so the same answer gives a commit with the same
 * content hash.
 *
 * <h2>When it writes nothing</h2>
 *
 * <p>It returns nothing when it has already recommended on the kourier, when the kourier has
 * no outstanding Mail triage request or no Mail message, when it has no content grant, and
 * when the model gives no usable answer. It never guesses a disposition. {@link #lastError}
 * says why the latest call wrote nothing because of a failure.
 */
public final class LanguageService implements Service {

    /** The most characters of a reason that the service writes into Grounds text. */
    public static final int REASON_LIMIT = 500;

    /** The mail dispositions the service chooses among, in the order they are offered. */
    public static final List<KourierTerm> DISPOSITIONS = List.of(
            KourierTerm.ARCHIVE_MAIL, KourierTerm.REPLY_NEEDED, KourierTerm.DEFER_MAIL,
            KourierTerm.DELEGATE_MAIL, KourierTerm.UNSUBSCRIBE_FROM_LIST, KourierTerm.MARK_AS_JUNK,
            KourierTerm.KEEP_IN_INBOX);

    private static final KourierPattern RECOMMENDATION = KourierPattern.RECOMMENDATION;
    private static final KourierPattern MESSAGE = KourierPattern.MAIL_MESSAGE;
    private static final KourierPattern REQUEST = KourierPattern.KOURIER_REQUEST;
    private static final UUID ASSERT = KourierTerm.ASSERT_MOVE.id();
    private static final UUID CHOOSE = KourierTerm.CHOOSE_DISPOSITION.id();

    private final ServiceKey key;
    private final DispositionModel model;
    private volatile String lastError;

    /**
     * Creates a language service.
     *
     * @param key   the service's key, with its signing and encryption private halves
     * @param model the model that chooses a disposition for a message's text
     */
    public LanguageService(ServiceKey key, DispositionModel model) {
        this.key = key;
        this.model = model;
    }

    /**
     * Creates a language service that signs and opens content with a service's current key on
     * this station.
     *
     * @param vault   the station's key vault
     * @param service the language service's concept UUID
     * @param model   the model that chooses a disposition for a message's text
     * @return the service
     * @throws KourierException if the service has no key on this station
     */
    public static LanguageService of(KeyVault vault, UUID service, DispositionModel model) {
        return new LanguageService(vault.serviceKey(service), model);
    }

    /**
     * The names of the seven mail dispositions, in the order they are offered to the model.
     *
     * @return the names
     */
    public static List<String> dispositionNames() {
        List<String> names = new ArrayList<>();
        for (KourierTerm disposition : DISPOSITIONS) {
            names.add(disposition.termName());
        }
        return names;
    }

    /**
     * The service's identity.
     *
     * @return the service concept's UUID, the STAMP author of its commits
     */
    @Override
    public UUID service() {
        return key.service();
    }

    /**
     * The coordinate signature for the service's Service capability semantic: the view it
     * computes with, then the model, its version and its prompt as the model names them, so
     * that a replay can name them.
     *
     * @return the coordinate signature, on one line
     */
    public String coordinateSignature() {
        return "development latest; " + model.signature();
    }

    /**
     * Why the latest call of {@link #contribute} wrote nothing, when that was a failure: no
     * content grant, a message that does not match its digest, or a model that gave no usable
     * answer. It is empty after a call that wrote a commit and after a call that had nothing
     * to do. It never contains a credential.
     *
     * @return the latest error, in words a person can read
     */
    public Optional<String> lastError() {
        return Optional.ofNullable(lastError);
    }

    /**
     * Reads a kourier and writes at most one commit: the service's assertion of the mail
     * disposition its model chose for the message, with the reason encrypted in Grounds text,
     * as the class description sets out.
     *
     * @param commits the kourier's commits, in canonical order
     * @return the service's signed commit, or empty when it has nothing to add, the kourier
     *         has used up its hop budget (the model is then not asked), or the model gave no
     *         usable answer
     */
    @Override
    public Optional<Commit> contribute(List<Commit> commits) {
        lastError = null;
        if (commits.isEmpty() || KourierFile.hopBudgetReached(commits)) {
            return Optional.empty();
        }
        KourierView view = KourierView.of(commits);
        if (view.latest(MESSAGE).isEmpty() || !triageOutstanding(view) || hasRecommended(view)) {
            return Optional.empty();
        }
        byte[] contentKey;
        MessageText text;
        try {
            contentKey = MailKourier.contentKey(commits, key);
            text = MessageText.of(MailKourier.messageContent(commits, key));
        } catch (KourierException e) {
            lastError = e.getMessage();
            return Optional.empty();
        }
        List<String> names = dispositionNames();
        DispositionAnswer answer;
        try {
            answer = model.choose(text, names);
        } catch (LanguageModelException e) {
            lastError = e.getMessage();
            return Optional.empty();
        }
        int chosen = answer == null ? -1 : names.indexOf(answer.disposition());
        if (chosen < 0) {
            lastError = "The model answered with a disposition that is not allowed.";
            return Optional.empty();
        }
        if (answer.reason() == null || answer.reason().isBlank()) {
            lastError = "The model gave no reason for its disposition.";
            return Optional.empty();
        }
        UUID disposition = DISPOSITIONS.get(chosen).id();

        List<Commit> heads = KourierFile.heads(commits);
        UUID kourier = heads.getFirst().kourier();
        List<UUID> headIds = new ArrayList<>();
        long latest = Long.MIN_VALUE;
        for (Commit head : heads) {
            headIds.add(head.id());
            latest = Math.max(latest, head.time());
        }
        UUID recommendation = MailKourier.recommendationId(kourier, service(), kourier, ASSERT, CHOOSE,
                disposition);
        return Optional.of(new CommitBuilder(kourier, service(), KourierTerm.KOURIER_MODULE.id(), latest + 1, heads)
                .semantic(recommendation, RECOMMENDATION, kourier,
                        ASSERT, CHOOSE, KourierTerm.CONCEPT_SELECTION.id(), disposition,
                        KourierTerm.GROUND_NOT_APPLICABLE.id(), KourierTerm.AES_256_GCM_CIPHER.id(),
                        ContentCrypto.encryptText(contentKey, kourier, recommendation, capped(answer.reason())),
                        headIds, List.of())
                .seal(key));
    }

    /** The reason, stripped and cut at the limit without splitting a character. */
    private static String capped(String reason) {
        String stripped = reason.strip();
        if (stripped.length() <= REASON_LIMIT) {
            return stripped;
        }
        int end = Character.isHighSurrogate(stripped.charAt(REASON_LIMIT - 1)) ? REASON_LIMIT - 1 : REASON_LIMIT;
        return stripped.substring(0, end);
    }

    private static boolean triageOutstanding(KourierView view) {
        for (KourierView.Entry request : view.outstandingRequests()) {
            if (Ids.uuid(request.field(REQUEST, "Request topic").getPublicId())
                    .equals(KourierTerm.MAIL_TRIAGE.id())) {
                return true;
            }
        }
        return false;
    }

    private boolean hasRecommended(KourierView view) {
        for (KourierView.Entry entry : view.latest(RECOMMENDATION)) {
            if (entry.author().equals(service())) {
                return true;
            }
        }
        return false;
    }
}
