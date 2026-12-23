package network.ike.kourier.curator;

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
import network.ike.kourier.station.file.FileKourierStation;
import network.ike.kourier.runner.CuratorHold;
import network.ike.kourier.mail.reading.MailReader;
import network.ike.kourier.mail.reading.MailReading;
import network.ike.kourier.service.language.MessageText;

import dev.ikm.tinkar.schema.PublicId;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.UUID;

/**
 * The curator's desk at one station: the kouriers there that wait for the curator, opened with the
 * curator service's key, and the commit that records a person's decision about one of them.
 *
 * <p>The desk reads the station and writes nothing to it. The commit {@link #decide} returns is
 * the curator's bundle, whose prior commit is the round close the kourier waits on; the caller
 * delivers it to the station the way any other kourier file arrives.
 */
public final class CuratorDesk {

    private static final KourierPattern RECOMMENDATION = KourierPattern.RECOMMENDATION;
    private static final KourierPattern SCORE = KourierPattern.RECOMMENDATION_SCORE;
    private static final KourierPattern MESSAGE = KourierPattern.MAIL_MESSAGE;
    private static final Map<UUID, KourierTerm> TERMS = new HashMap<>();

    static {
        for (KourierTerm term : KourierTerm.values()) {
            TERMS.put(term.id(), term);
        }
    }

    /** The dispositions a person may choose, in the order a person is offered them. */
    public static final List<KourierTerm> DISPOSITIONS = List.of(KourierTerm.REPLY_NEEDED, KourierTerm.ARCHIVE_MAIL,
            KourierTerm.KEEP_IN_INBOX, KourierTerm.DEFER_MAIL, KourierTerm.DELEGATE_MAIL,
            KourierTerm.UNSUBSCRIBE_FROM_LIST, KourierTerm.MARK_AS_JUNK);

    private final FileKourierStation station;
    private final ServiceKey curator;
    private final Map<UUID, String> serviceNames;

    /**
     * Opens the desk.
     *
     * @param station      the station that holds the kouriers
     * @param curator      the curator service's keys, with its private keys
     * @param serviceNames the name a person reads for each service; a service with no name is shown
     *                     by its UUID
     */
    public CuratorDesk(FileKourierStation station, ServiceKey curator, Map<UUID, String> serviceNames) {
        this.station = Objects.requireNonNull(station, "station");
        this.curator = Objects.requireNonNull(curator, "curator");
        this.serviceNames = Map.copyOf(serviceNames);
    }

    /**
     * The kouriers at the station that wait for the curator, the most recently received first.
     *
     * @return the waiting kouriers
     */
    public List<WaitingKourier> waiting() {
        List<WaitingKourier> waiting = new ArrayList<>();
        for (UUID kourier : station.kouriers()) {
            if (station.isSetAside(kourier)) {
                continue;
            }
            Optional<List<Commit>> commits = station.commits(kourier);
            if (commits.isPresent() && CuratorHold.waitingOn(commits.get()).isPresent()) {
                waiting.add(read(commits.get()));
            }
        }
        waiting.sort(Comparator.comparing(WaitingKourier::received).reversed());
        return List.copyOf(waiting);
    }

    /**
     * One kourier that waits for the curator.
     *
     * @param kourier the kourier's UUID
     * @return the kourier, empty when the station does not hold it or it is not waiting
     */
    public Optional<WaitingKourier> waiting(UUID kourier) {
        return station.commits(kourier)
                .filter(commits -> CuratorHold.waitingOn(commits).isPresent())
                .map(this::read);
    }

    /**
     * Writes the curator's bundle that records a decision about a waiting kourier. The station is
     * not changed: deliver the kourier with this commit added, as {@link #withDecision} gives it.
     *
     * @param kourier  the kourier's UUID
     * @param decision what the person decided
     * @param now      the time of the decision; the commit's time is never before its prior's
     * @return the signed commit
     * @throws KourierException if the station does not hold the kourier, it is not waiting for the
     *                          curator, or the decision names a recommendation that does not stand
     *                          on it or a disposition a person may not choose
     */
    public Commit decide(UUID kourier, Decision decision, Instant now) {
        List<Commit> commits = station.commits(kourier)
                .orElseThrow(() -> new KourierException("This station holds no kourier " + kourier + "."));
        Commit head = CuratorHold.waitingOn(commits)
                .orElseThrow(() -> new KourierException("The kourier " + kourier + " is not waiting for the curator."));
        long time = Math.max(now.toEpochMilli(), head.time() + 1);
        CommitBuilder bundle = new CommitBuilder(kourier, curator.service(), KourierTerm.KOURIER_MODULE.id(), time,
                List.of(head));
        Map<UUID, KourierView.Entry> standing = standingAssertions(commits);
        List<UUID> read = List.of(head.id());
        UUID cipher = KourierTerm.AES_256_GCM_CIPHER.id();
        UUID noGround = KourierTerm.GROUND_NOT_APPLICABLE.id();
        switch (decision) {
            case Decision.Accept accept -> {
                KourierView.Entry target = standingOne(standing, accept.recommendation());
                move(bundle, kourier, target, KourierTerm.CONCEDE_MOVE.id(), noGround, new byte[0], read);
            }
            case Decision.Choose choose -> {
                if (DISPOSITIONS.stream().noneMatch(term -> term.id().equals(choose.disposition()))) {
                    throw new KourierException(choose.disposition() + " is not a disposition a person may choose.");
                }
                UUID operation = KourierTerm.CHOOSE_DISPOSITION.id();
                UUID move = KourierTerm.ASSERT_MOVE.id();
                bundle.semantic(MailKourier.recommendationId(kourier, curator.service(), kourier, move, operation,
                                choose.disposition()), RECOMMENDATION, kourier,
                        move, operation, KourierTerm.CONCEPT_SELECTION.id(), choose.disposition(), noGround, cipher,
                        new byte[0], read, List.of());
            }
            case Decision.Dismiss ignored -> {
                if (standing.isEmpty()) {
                    throw new KourierException("No recommendation stands on the kourier " + kourier + " to dismiss.");
                }
                for (KourierView.Entry target : standing.values()) {
                    move(bundle, kourier, target, KourierTerm.RETRACT_MOVE.id(), noGround, new byte[0], read);
                }
            }
            case Decision.AskAgain ask -> {
                KourierView.Entry target = standingOne(standing, ask.recommendation());
                UUID id = recommendationId(kourier, target, KourierTerm.CHALLENGE_MOVE.id());
                byte[] grounds = ContentCrypto.encryptText(MailKourier.contentKey(commits, curator), kourier, id,
                        ask.reason());
                move(bundle, kourier, target, KourierTerm.CHALLENGE_MOVE.id(), KourierTerm.OWNER_INSTRUCTION.id(),
                        grounds, read);
            }
        }
        return bundle.seal(curator);
    }

    /**
     * The kourier's commits with the curator's decision added, ready to be delivered to the station.
     *
     * @param decision the commit {@link #decide} returned
     * @return the kourier's commits, in canonical order
     * @throws KourierException if the station does not hold the decision's kourier
     */
    public List<Commit> withDecision(Commit decision) {
        List<Commit> commits = station.commits(decision.kourier())
                .orElseThrow(() -> new KourierException("This station holds no kourier " + decision.kourier() + "."));
        return KourierFile.merge(commits, List.of(decision));
    }

    private void move(CommitBuilder bundle, UUID kourier, KourierView.Entry target, UUID move, UUID groundClass,
                      byte[] grounds, List<UUID> read) {
        bundle.semantic(recommendationId(kourier, target, move), RECOMMENDATION, target.semantic(),
                move, concept(target, "Recommended operation"), concept(target, "Formal system"),
                concept(target, "Recommended value"), groundClass, KourierTerm.AES_256_GCM_CIPHER.id(), grounds, read,
                List.of());
    }

    private UUID recommendationId(UUID kourier, KourierView.Entry target, UUID move) {
        return MailKourier.recommendationId(kourier, curator.service(), target.semantic(), move,
                concept(target, "Recommended operation"), concept(target, "Recommended value"));
    }

    private static KourierView.Entry standingOne(Map<UUID, KourierView.Entry> standing, UUID recommendation) {
        KourierView.Entry target = standing.get(recommendation);
        if (target == null) {
            throw new KourierException("No recommendation " + recommendation + " stands on the kourier.");
        }
        return target;
    }

    /**
     * The assertions that stand on a kourier: Assert moves that no later Retract move withdrew and
     * no Refine move superseded.
     */
    private static Map<UUID, KourierView.Entry> standingAssertions(List<Commit> commits) {
        List<KourierView.Entry> recommendations = KourierView.of(KourierFile.order(commits)).latest(RECOMMENDATION);
        Set<UUID> withdrawn = new HashSet<>();
        for (KourierView.Entry entry : recommendations) {
            if (concept(entry, "Dialog move").equals(KourierTerm.RETRACT_MOVE.id())) {
                withdrawn.add(entry.referencedComponent());
            }
            for (PublicId superseded : entry.field(RECOMMENDATION, "Superseded recommendations").getPublicIds()
                    .getPublicIdsList()) {
                withdrawn.add(Ids.uuid(superseded));
            }
        }
        Map<UUID, KourierView.Entry> standing = new LinkedHashMap<>();
        for (KourierView.Entry entry : recommendations) {
            if (concept(entry, "Dialog move").equals(KourierTerm.ASSERT_MOVE.id())
                    && !withdrawn.contains(entry.semantic())) {
                standing.put(entry.semantic(), entry);
            }
        }
        return standing;
    }

    private WaitingKourier read(List<Commit> commits) {
        List<Commit> ordered = KourierFile.order(commits);
        KourierView view = KourierView.of(ordered);
        UUID kourier = ordered.getFirst().kourier();
        KourierView.Entry message = view.latest(MESSAGE).getFirst();
        String subject = message.field(MESSAGE, "Subject line").getStringValue();
        MessageText text;
        MailReading reading;
        try {
            byte[] content = MailKourier.messageContent(ordered, curator);
            text = MessageText.of(content);
            reading = MailReader.read(content);
        } catch (KourierException e) {
            String why = "The message could not be opened with this curator's key: " + e.getMessage();
            text = MessageText.capped(why);
            reading = MailReading.unreadable(subject, why);
        }
        long round = 0;
        for (KourierView.Entry close : view.latest(KourierPattern.ROUND_CLOSE)) {
            round = Math.max(round, close.field(KourierPattern.ROUND_CLOSE, "Round number").getLong().getValue());
        }
        Map<UUID, Float> scores = new HashMap<>();
        for (KourierView.Entry score : view.latest(SCORE)) {
            if (concept(score, SCORE, "Score kind").equals(KourierTerm.CALIBRATED_PROBABILITY.id())) {
                scores.merge(score.referencedComponent(), score.field(SCORE, "Score value").getFloatValue(), Math::max);
            }
        }
        List<Suggestion> suggestions = new ArrayList<>();
        for (KourierView.Entry entry : standingAssertions(ordered).values()) {
            UUID value = concept(entry, "Recommended value");
            Float score = scores.get(entry.semantic());
            suggestions.add(new Suggestion(entry.semantic(), entry.author(),
                    serviceNames.getOrDefault(entry.author(), entry.author().toString()),
                    entry.author().equals(curator.service()), value,
                    Optional.ofNullable(TERMS.get(value)).map(KourierTerm::termName).orElse(value.toString()),
                    score == null ? OptionalDouble.empty() : OptionalDouble.of(score), grounds(ordered, entry)));
        }
        suggestions.sort(Comparator.comparing((Suggestion s) -> !s.byCurator())
                .thenComparing(s -> -s.probability().orElse(-1.0))
                .thenComparing(s -> s.recommendation().toString()));
        return new WaitingKourier(kourier, subject, message.field(MESSAGE, "Sender").getStringValue(),
                Instant.ofEpochMilli(message.field(MESSAGE, "Received time").getTimeValue()),
                text.text(), text.truncated(), reading,
                message.field(MESSAGE, "Authentication results").getStringValue(), round, ordered.size(),
                suggestions);
    }

    private String grounds(List<Commit> commits, KourierView.Entry entry) {
        if (entry.field(RECOMMENDATION, "Grounds text").getBytesValue().isEmpty()) {
            return "";
        }
        try {
            return MailKourier.groundsText(commits, entry.semantic(), curator);
        } catch (KourierException e) {
            return "";
        }
    }

    private static UUID concept(KourierView.Entry entry, String meaning) {
        return concept(entry, RECOMMENDATION, meaning);
    }

    private static UUID concept(KourierView.Entry entry, KourierPattern pattern, String meaning) {
        return Ids.uuid(entry.field(pattern, meaning).getPublicId());
    }
}
