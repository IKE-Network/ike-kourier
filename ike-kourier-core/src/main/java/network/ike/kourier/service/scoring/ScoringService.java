package network.ike.kourier.service.scoring;

import dev.ikm.tinkar.schema.PublicId;
import network.ike.kourier.Commit;
import network.ike.kourier.CommitBuilder;
import network.ike.kourier.Ids;
import network.ike.kourier.KourierFile;
import network.ike.kourier.KourierPattern;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.KourierView;
import network.ike.kourier.MailKourier;
import network.ike.kourier.ServiceKey;
import network.ike.kourier.api.KeyVault;
import network.ike.kourier.api.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The scoring service of mail triage: it scores each open recommendation on a kourier and
 * asserts the disposition it finds likeliest.
 *
 * <h2>What it reads</h2>
 *
 * <p>From the kourier: the Sender and List identifier fields of the Mail message, the state of
 * the kourier's requests, and the moves and values of the recommendations and scores already
 * written. From outside the kourier: the {@link ScoringHistory} and the {@link ScoringPrior} it
 * was made with, and nothing else. It holds no content grant, opens no encrypted field, and
 * writes its recommendation with empty grounds: no bytes, the ground class Ground not
 * applicable, and the content cipher concept the pattern requires.
 *
 * <h2>What it computes</h2>
 *
 * <p>Every score it writes has the kind Calibrated probability: the chance the owner would
 * accept the recommended disposition, from zero to one. For a disposition {@code d} on a
 * message whose {@link HistoryKey} is {@code k} (its list, or its sender when it came from no
 * list):
 *
 * <pre>
 *   N    = the settled kouriers in the history with key k, other than this kourier
 *   n(d) = those of the N that were settled with disposition d
 *   p(d) = prior(d) + (n(d) - N * prior(d)) / (N + strength)
 * </pre>
 *
 * <p>which is the smoothed frequency {@code (n(d) + strength * prior(d)) / (N + strength)},
 * written so that with no history it is the prior exactly. With the uniform prior it is
 * {@code (n(d) + 1) / (N + 7)}. The Score evidence count is {@code N}: zero means the score is
 * the prior and rests on no settled kourier. A message with neither a sender nor a List
 * identifier has no key, and its scores are the prior with evidence count zero.
 *
 * <h2>What it writes</h2>
 *
 * <p>An open recommendation is an Assert move on the kourier with the operation Choose
 * disposition and a mail disposition as its value, that its own service has neither retracted
 * nor replaced by a refinement. Shown a kourier with an outstanding Mail triage request, the
 * service writes one commit with, in this order:
 *
 * <ol>
 *   <li>if it has made no recommendation on the kourier yet, an Assert recommendation of the
 *       disposition with the highest {@code p(d)}, the earliest in
 *       {@link ScoringPrior#DISPOSITIONS} winning a tie, and that recommendation's score;</li>
 *   <li>a score for every open recommendation it has not scored yet, in the order the
 *       recommendations were first written.</li>
 * </ol>
 *
 * <p>It returns nothing when there is nothing left to write, when the kourier has no
 * outstanding Mail triage request, or when the kourier has no Mail message. It writes a score
 * once and never revises it.
 *
 * <p>The commit's prior commits are the heads it was shown, its Read binding names the same
 * heads, and its STAMP time is one millisecond after the latest of them. Every UUID follows
 * from the kourier, the service and the move, so the same commits, history and prior give a
 * commit with the same content hash, and with the same key the same signature.
 */
public final class ScoringService implements Service {

    private static final KourierPattern RECOMMENDATION = KourierPattern.RECOMMENDATION;
    private static final KourierPattern SCORE = KourierPattern.RECOMMENDATION_SCORE;
    private static final KourierPattern MESSAGE = KourierPattern.MAIL_MESSAGE;
    private static final KourierPattern REQUEST = KourierPattern.KOURIER_REQUEST;
    private static final UUID ASSERT = KourierTerm.ASSERT_MOVE.id();
    private static final UUID RETRACT = KourierTerm.RETRACT_MOVE.id();
    private static final UUID CHOOSE = KourierTerm.CHOOSE_DISPOSITION.id();
    private static final UUID SCORE_KIND = KourierTerm.CALIBRATED_PROBABILITY.id();

    private final ServiceKey key;
    private final ScoringHistory history;
    private final ScoringPrior prior;

    /**
     * A score as the service computes it.
     *
     * @param probability   the calibrated probability, from zero to one
     * @param evidenceCount the number of settled kouriers it rests on
     */
    public record Score(float probability, long evidenceCount) {
    }

    /**
     * Creates a scoring service with the uniform prior.
     *
     * @param key     the service's key, with its signing private half
     * @param history the settled kouriers the service scores from
     */
    public ScoringService(ServiceKey key, ScoringHistory history) {
        this(key, history, ScoringPrior.uniform());
    }

    /**
     * Creates a scoring service.
     *
     * @param key     the service's key, with its signing private half
     * @param history the settled kouriers the service scores from
     * @param prior   what the service assumes where the history is silent
     */
    public ScoringService(ServiceKey key, ScoringHistory history, ScoringPrior prior) {
        this.key = key;
        this.history = history;
        this.prior = prior;
    }

    /**
     * Creates a scoring service that signs with a service's current key on this station, with the
     * uniform prior.
     *
     * @param vault   the station's key vault
     * @param service the scoring service's concept UUID
     * @param history the settled kouriers the service scores from
     * @return the service
     * @throws network.ike.kourier.KourierException if the service has no key on this station
     */
    public static ScoringService of(KeyVault vault, UUID service, ScoringHistory history) {
        return new ScoringService(vault.serviceKey(service), history);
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
     * The calibrated probability of a disposition for a message, and the evidence behind it,
     * by the rule in the class description.
     *
     * @param sender         the message's Sender field
     * @param listIdentifier the message's List identifier field
     * @param disposition    the mail disposition to score
     * @param kourier        the kourier being scored, which is left out of the evidence
     * @return the score
     */
    public Score score(String sender, String listIdentifier, KourierTerm disposition, UUID kourier) {
        double base = prior.probability(disposition);
        Optional<HistoryKey> historyKey = HistoryKey.of(sender, listIdentifier);
        if (historyKey.isEmpty()) {
            return new Score((float) base, 0L);
        }
        long total = history.settled(historyKey.get(), kourier);
        long matching = history.settled(historyKey.get(), disposition, kourier);
        double probability = base + (matching - total * base) / (total + prior.strength());
        return new Score((float) probability, total);
    }

    /**
     * The disposition the rule finds likeliest for a message: the one with the highest
     * calibrated probability, the earliest in {@link ScoringPrior#DISPOSITIONS} winning a tie.
     *
     * @param sender         the message's Sender field
     * @param listIdentifier the message's List identifier field
     * @param kourier        the kourier being scored, which is left out of the evidence
     * @return the mail disposition
     */
    public KourierTerm likeliest(String sender, String listIdentifier, UUID kourier) {
        KourierTerm best = ScoringPrior.DISPOSITIONS.getFirst();
        float bestProbability = score(sender, listIdentifier, best, kourier).probability();
        for (KourierTerm disposition : ScoringPrior.DISPOSITIONS) {
            float probability = score(sender, listIdentifier, disposition, kourier).probability();
            if (probability > bestProbability) {
                best = disposition;
                bestProbability = probability;
            }
        }
        return best;
    }

    /**
     * Reads a kourier and writes at most one commit: the service's assertion of the likeliest
     * disposition if it has made none, and a score for each open recommendation it has not
     * scored, as the class description sets out.
     *
     * @param commits the kourier's commits, in canonical order
     * @return the service's signed commit, or empty when it has nothing to add or the kourier
     *         has used up its hop budget
     */
    @Override
    public Optional<Commit> contribute(List<Commit> commits) {
        if (commits.isEmpty()) {
            return Optional.empty();
        }
        KourierView view = KourierView.of(commits);
        List<KourierView.Entry> messages = view.latest(MESSAGE);
        if (messages.isEmpty() || !triageOutstanding(view) || KourierFile.hopBudgetReached(commits)) {
            return Optional.empty();
        }
        KourierView.Entry message = messages.getFirst();
        String sender = message.field(MESSAGE, "Sender").getStringValue();
        String listIdentifier = message.field(MESSAGE, "List identifier").getStringValue();

        List<Commit> heads = KourierFile.heads(commits);
        UUID kourier = heads.getFirst().kourier();
        List<UUID> headIds = new ArrayList<>();
        long latest = Long.MIN_VALUE;
        for (Commit head : heads) {
            headIds.add(head.id());
            latest = Math.max(latest, head.time());
        }
        CommitBuilder builder = new CommitBuilder(kourier, service(), KourierTerm.KOURIER_MODULE.id(),
                latest + 1, heads);
        boolean wrote = false;

        List<KourierView.Entry> recommendations = view.latest(RECOMMENDATION);
        if (!hasRecommended(recommendations)) {
            KourierTerm disposition = likeliest(sender, listIdentifier, kourier);
            UUID recommendation = MailKourier.recommendationId(kourier, service(), kourier, ASSERT, CHOOSE,
                    disposition.id());
            builder.semantic(recommendation, RECOMMENDATION, kourier,
                    ASSERT, CHOOSE, KourierTerm.CONCEPT_SELECTION.id(), disposition.id(),
                    KourierTerm.GROUND_NOT_APPLICABLE.id(), KourierTerm.AES_256_GCM_CIPHER.id(), new byte[0],
                    headIds, List.of());
            write(builder, recommendation, score(sender, listIdentifier, disposition, kourier));
            wrote = true;
        }
        Set<UUID> withdrawn = withdrawn(view, recommendations);
        for (KourierView.Entry entry : recommendations) {
            Optional<KourierTerm> disposition = openDisposition(entry, kourier, withdrawn);
            if (disposition.isPresent()
                    && view.history(MailKourier.scoreId(entry.semantic(), service(), SCORE_KIND)).isEmpty()) {
                write(builder, entry.semantic(), score(sender, listIdentifier, disposition.get(), kourier));
                wrote = true;
            }
        }
        return wrote ? Optional.of(builder.seal(key)) : Optional.empty();
    }

    private void write(CommitBuilder builder, UUID recommendation, Score score) {
        builder.semantic(MailKourier.scoreId(recommendation, service(), SCORE_KIND), SCORE, recommendation,
                SCORE_KIND, score.probability(), score.evidenceCount());
    }

    private static boolean triageOutstanding(KourierView view) {
        for (KourierView.Entry request : view.outstandingRequests()) {
            if (concept(request, REQUEST, "Request topic").equals(KourierTerm.MAIL_TRIAGE.id())) {
                return true;
            }
        }
        return false;
    }

    private boolean hasRecommended(List<KourierView.Entry> recommendations) {
        for (KourierView.Entry entry : recommendations) {
            if (entry.author().equals(service())) {
                return true;
            }
        }
        return false;
    }

    /**
     * The recommendations that no longer stand: each one its own service retracted, and each
     * one its own service named as superseded by a later recommendation.
     */
    private static Set<UUID> withdrawn(KourierView view, List<KourierView.Entry> recommendations) {
        Set<UUID> withdrawn = new HashSet<>();
        for (KourierView.Entry entry : recommendations) {
            if (concept(entry, RECOMMENDATION, "Dialog move").equals(RETRACT)
                    && writtenBy(view, entry.referencedComponent(), entry.author())) {
                withdrawn.add(entry.referencedComponent());
            }
            for (PublicId superseded : entry.field(RECOMMENDATION, "Superseded recommendations")
                    .getPublicIds().getPublicIdsList()) {
                UUID target = Ids.uuid(superseded);
                if (writtenBy(view, target, entry.author())) {
                    withdrawn.add(target);
                }
            }
        }
        return withdrawn;
    }

    private static boolean writtenBy(KourierView view, UUID semantic, UUID author) {
        List<KourierView.Entry> versions = view.history(semantic);
        return !versions.isEmpty() && versions.getLast().author().equals(author);
    }

    /** The disposition an entry recommends when the entry is an open recommendation. */
    private static Optional<KourierTerm> openDisposition(KourierView.Entry entry, UUID kourier,
                                                         Set<UUID> withdrawn) {
        if (!entry.referencedComponent().equals(kourier)
                || withdrawn.contains(entry.semantic())
                || !concept(entry, RECOMMENDATION, "Dialog move").equals(ASSERT)
                || !concept(entry, RECOMMENDATION, "Recommended operation").equals(CHOOSE)) {
            return Optional.empty();
        }
        return ScoringPrior.disposition(concept(entry, RECOMMENDATION, "Recommended value"));
    }

    private static UUID concept(KourierView.Entry entry, KourierPattern pattern, String meaningName) {
        return Ids.uuid(entry.field(pattern, meaningName).getPublicId());
    }
}
