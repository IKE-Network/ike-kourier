package network.ike.kourier.kernel;

import dev.ikm.tinkar.schema.Field;
import dev.ikm.tinkar.schema.PublicId;
import dev.ikm.tinkar.schema.SemanticChronology;
import dev.ikm.tinkar.schema.TinkarMsg;
import network.ike.kourier.Commit;
import network.ike.kourier.CommitBuilder;
import network.ike.kourier.Ids;
import network.ike.kourier.KourierException;
import network.ike.kourier.KourierFile;
import network.ike.kourier.KourierPattern;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.KourierView;
import network.ike.kourier.MailKourier;
import network.ike.kourier.StationKey;
import network.ike.kourier.api.CapabilityRegistry;
import network.ike.kourier.api.Station;
import network.ike.kourier.api.TurnPolicy;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The station that closes a round. It checks each station bundle, asks the turn policy what
 * happens next, writes the Round close that joins the round's bundles, and settles the kourier
 * when the policy says so.
 *
 * <p>The kernel is a pure function of the commits it is shown, its turn policy and its registry.
 * It holds no content grant and reads no message content and no grounds text: it reads the
 * envelope, the requests, its own Round closes, and of each recommendation the move, the target
 * and the value.
 *
 * <h2>What counts</h2>
 *
 * <p>The launch commit is the first commit in canonical order. The kernel's own commits are
 * those its station authored. Every other commit is a bundle. The kernel reads the state of the
 * requests, the hop budget and the earlier rounds only from the launch commit and its own
 * commits, so a bundle that writes a request or a Round close changes nothing the kernel does.
 * A recommendation counts when the bundle that wrote it is not side-logged.
 *
 * <h2>When a round is closed</h2>
 *
 * <p>The round's bundles are the bundles that no earlier Round close lists, cast or side-logged.
 * The kernel writes nothing when the kourier has no outstanding request, when the number of
 * commits after the launch commit has reached the envelope's hop budget (delivery rule D9),
 * when the envelope's Governing policy is not the turn policy this kernel runs, or when there
 * is no bundle to close over. A kernel never closes a round under rules it does not run.
 *
 * <h2>Legality</h2>
 *
 * <p>The bundles are judged in canonical order. A bundle is cast when it breaks none of these
 * rules, and is otherwise side-logged with the first rule it breaks, as a {@link Refusal}.
 *
 * <ol>
 * <li>Its author has a Station capability in the registry for the topic of an outstanding
 * request.</li>
 * <li>The Dialog move of each Recommendation it writes is among that capability's admissible
 * moves.</li>
 * <li>A concede, challenge, defend, retract or refine move has a recommendation as its
 * target.</li>
 * <li>The target of each Recommendation is the kourier's envelope, or a recommendation that
 * counts and was written by a commit the bundle read. The commits a bundle read are its prior
 * commits and their ancestors.</li>
 * <li>No bundle already cast, in this round or an earlier one, has the same author and the same
 * prior commits.</li>
 * </ol>
 *
 * <h2>The Round close</h2>
 *
 * <p>The round number is one more than the number of Round closes the kernel has written. The
 * turn policy is shown the commits that are not bundles of this round, and the legal bundles.
 * The Round close lists the legal bundles under Cast bundles and the others under Side-logged
 * bundles, both in canonical order, with the policy's routing decision. Its prior commits are
 * the round's bundles and every other head, in canonical order, so the kourier has one head
 * after it.
 *
 * <h2>The STAMP time</h2>
 *
 * <p>The commit's time is one millisecond after the latest of its prior commits. Every commit
 * the kernel was shown is a prior commit or an ancestor of one, so the time is later than every
 * commit shown, and it follows from the commits alone.
 *
 * <h2>Settling</h2>
 *
 * <p>When the policy routes to Settle thread, the kernel takes the first recommendation of the
 * policy's order, the most preferred. While that recommendation is a Concede move, it steps to
 * the recommendation conceded to. The recommendation it stops at is the one the thread settles
 * on, and its Recommended value is the Chosen disposition. The Settled recommendations are the
 * recommendations stepped through, from the one settled on to the policy's first. So a
 * curator's concession of a station's assertion settles on the assertion's value and lists the
 * assertion and then the concession, and an assertion the policy prefers directly settles on
 * its own value and lists itself alone. The same commit marks every outstanding request
 * Request satisfied, with its topic and statement tree unchanged, and writes a Kourier
 * performance on each whose disposition is the Chosen disposition.
 *
 * <h2>Closing unsettled</h2>
 *
 * <p>When the policy routes to Close thread, the same commit writes the Kourier disposition
 * with the outcome Thread closed unsettled, the Chosen disposition No disposition chosen and no
 * Settled recommendations, and marks every outstanding request Request unsatisfiable with the
 * reason {@link #CLOSED_UNSETTLED_REASON}. It writes no Kourier performance. The kourier is then
 * at rest, and an effector has nothing to carry out.
 */
public final class Kernel implements Station {

    private static final KourierPattern RECOMMENDATION = KourierPattern.RECOMMENDATION;
    private static final KourierPattern ROUND_CLOSE = KourierPattern.ROUND_CLOSE;
    private static final KourierPattern REQUEST = KourierPattern.KOURIER_REQUEST;

    private static final Set<UUID> MOVES_ON_A_RECOMMENDATION = Set.of(
            KourierTerm.CONCEDE_MOVE.id(), KourierTerm.CHALLENGE_MOVE.id(), KourierTerm.DEFEND_MOVE.id(),
            KourierTerm.RETRACT_MOVE.id(), KourierTerm.REFINE_MOVE.id());

    /** The Request state reason the kernel writes when the curator closes a dialog unsettled. */
    public static final String CLOSED_UNSETTLED_REASON = "The curator closed the dialog without a settled assertion.";

    private static final Set<UUID> ROUTING_DECISIONS = Set.of(KourierTerm.ANOTHER_ROUND.id(),
            KourierTerm.SURFACE_TO_CURATOR.id(), KourierTerm.SETTLE_THREAD.id(),
            KourierTerm.CLOSE_THREAD.id());

    private final StationKey key;
    private final TurnPolicy policy;
    private final CapabilityRegistry registry;

    /**
     * Creates a kernel.
     *
     * @param key      the kernel station's key, with its private half
     * @param policy   the turn policy that routes each round
     * @param registry the registry that says which stations exist and which moves each may make
     */
    public Kernel(StationKey key, TurnPolicy policy, CapabilityRegistry registry) {
        this.key = key;
        this.policy = policy;
        this.registry = registry;
    }

    /**
     * The kernel's identity.
     *
     * @return the kernel station concept's UUID, the STAMP author of its commits
     */
    @Override
    public UUID station() {
        return key.station();
    }

    /**
     * Closes the round whose bundles no earlier Round close lists, and settles the kourier when
     * the turn policy routes to Settle thread. The class description gives the rules.
     *
     * @param commits the kourier's commits, in any order
     * @return the kernel's signed commit, or empty when the kourier has no outstanding request,
     *         has used up its hop budget, is governed by another turn policy, or has no bundle to close over
     * @throws KourierException if the policy returns a decision that is not a Routing decision,
     *                          or settles without a first recommendation that counts
     */
    @Override
    public Optional<Commit> contribute(List<Commit> commits) {
        Optional<Round> judged = round(commits);
        if (judged.isEmpty()) {
            return Optional.empty();
        }
        Round round = judged.get();
        TurnPolicy.Routing routing = policy.route(round.before(), round.cast());
        if (routing == null || !ROUTING_DECISIONS.contains(routing.decision())) {
            throw new KourierException("The turn policy did not return a Routing decision.");
        }
        UUID kourier = round.before().getFirst().kourier();
        long latest = Long.MIN_VALUE;
        for (Commit prior : round.priors()) {
            latest = Math.max(latest, prior.time());
        }
        List<UUID> sideLogged = new ArrayList<>();
        for (Round.SideLogged refused : round.sideLogged()) {
            sideLogged.add(refused.bundle().id());
        }
        CommitBuilder builder = new CommitBuilder(kourier, station(), KourierTerm.KOURIER_MODULE.id(),
                latest + 1, round.priors())
                .semantic(MailKourier.roundCloseId(kourier, round.number()), ROUND_CLOSE, kourier,
                        round.number(), ids(round.cast()), sideLogged, routing.decision());
        if (routing.decision().equals(KourierTerm.SETTLE_THREAD.id())) {
            settle(builder, kourier, commits, round, routing.ordered());
        } else if (routing.decision().equals(KourierTerm.CLOSE_THREAD.id())) {
            closeUnsettled(builder, kourier, commits);
        }
        return Optional.of(builder.seal(key));
    }

    /**
     * Judges the round the kernel would close, without asking the turn policy and without
     * writing anything.
     *
     * @param commits the kourier's commits, in any order
     * @return the round with its legal bundles and its side-logged bundles, or empty when the
     *         kourier has no outstanding request, has used up its hop budget, is governed by another turn policy, or has no bundle
     *         to close over
     * @throws KourierException if a prior commit is missing or the launch commit writes no
     *                          envelope
     */
    public Optional<Round> round(List<Commit> commits) {
        List<Commit> ordered = KourierFile.order(commits);
        if (ordered.isEmpty()) {
            return Optional.empty();
        }
        Commit launch = ordered.getFirst();
        UUID kourier = launch.kourier();
        KourierView view = KourierView.of(ordered);

        List<UUID> topics = new ArrayList<>();
        for (KourierView.Entry request : outstandingRequests(view, launch)) {
            topics.add(Ids.uuid(request.field(REQUEST, "Request topic").getPublicId()));
        }
        if (topics.isEmpty() || KourierFile.hopBudgetReached(ordered) || !governs(view, launch)) {
            return Optional.empty();
        }

        Map<UUID, Commit> byId = new HashMap<>();
        for (Commit commit : ordered) {
            byId.put(commit.id(), commit);
        }
        Set<UUID> castIds = new HashSet<>();
        Set<UUID> sideLoggedIds = new HashSet<>();
        long number = 1;
        for (KourierView.Entry close : roundCloses(view)) {
            number++;
            castIds.addAll(uuids(close.field(ROUND_CLOSE, "Cast bundles")));
            sideLoggedIds.addAll(uuids(close.field(ROUND_CLOSE, "Side-logged bundles")));
        }

        List<Commit> before = new ArrayList<>();
        List<Commit> bundles = new ArrayList<>();
        List<Commit> castSoFar = new ArrayList<>();
        for (Commit commit : ordered) {
            boolean bundle = commit != launch && !commit.author().equals(station());
            if (bundle && !castIds.contains(commit.id()) && !sideLoggedIds.contains(commit.id())) {
                bundles.add(commit);
            } else {
                before.add(commit);
                if (castIds.contains(commit.id())) {
                    castSoFar.add(commit);
                }
            }
        }
        if (bundles.isEmpty()) {
            return Optional.empty();
        }

        List<Commit> cast = new ArrayList<>();
        List<Round.SideLogged> sideLogged = new ArrayList<>();
        for (Commit bundle : bundles) {
            Optional<Refusal> refusal = judge(bundle, kourier, topics, view, byId, sideLoggedIds, castSoFar);
            if (refusal.isPresent()) {
                sideLogged.add(new Round.SideLogged(bundle, refusal.get()));
                sideLoggedIds.add(bundle.id());
            } else {
                cast.add(bundle);
                castSoFar.add(bundle);
            }
        }

        Set<UUID> priorIds = new HashSet<>(ids(bundles));
        priorIds.addAll(ids(KourierFile.heads(ordered)));
        List<Commit> priors = new ArrayList<>();
        for (Commit commit : ordered) {
            if (priorIds.contains(commit.id())) {
                priors.add(commit);
            }
        }
        return Optional.of(new Round(number, before, cast, sideLogged, priors));
    }

    private Optional<Refusal> judge(Commit bundle, UUID kourier, List<UUID> topics, KourierView view,
                                    Map<UUID, Commit> byId, Set<UUID> sideLoggedIds, List<Commit> castSoFar) {
        Optional<Set<UUID>> admissible = admissibleMoves(bundle.author(), topics);
        if (admissible.isEmpty()) {
            return Optional.of(Refusal.UNKNOWN_STATION);
        }
        List<SemanticChronology> moves = new ArrayList<>();
        for (TinkarMsg record : bundle.records()) {
            if (record.hasSemanticChronology() && RECOMMENDATION.id().equals(
                    Ids.uuid(record.getSemanticChronology().getPatternForSemanticPublicId()))) {
                moves.add(record.getSemanticChronology());
            }
        }
        for (SemanticChronology move : moves) {
            if (!admissible.get().contains(dialogMove(move))) {
                return Optional.of(Refusal.MOVE_NOT_ADMITTED);
            }
        }
        for (SemanticChronology move : moves) {
            UUID target = Ids.uuid(move.getReferencedComponentPublicId());
            if (MOVES_ON_A_RECOMMENDATION.contains(dialogMove(move)) && !isRecommendation(view, target)) {
                return Optional.of(Refusal.TARGET_NOT_A_RECOMMENDATION);
            }
        }
        Set<UUID> read = ancestors(bundle, byId);
        for (SemanticChronology move : moves) {
            UUID target = Ids.uuid(move.getReferencedComponentPublicId());
            if (!target.equals(kourier) && !readRecommendation(view, target, read, sideLoggedIds)) {
                return Optional.of(Refusal.TARGET_NOT_READ);
            }
        }
        Set<UUID> priors = new HashSet<>(bundle.priors());
        for (Commit earlier : castSoFar) {
            if (earlier.author().equals(bundle.author()) && priors.equals(new HashSet<>(earlier.priors()))) {
                return Optional.of(Refusal.SAME_PRIOR_COMMITS);
            }
        }
        return Optional.empty();
    }

    private void settle(CommitBuilder builder, UUID kourier, List<Commit> commits, Round round,
                        List<UUID> preferred) {
        if (preferred == null || preferred.isEmpty()) {
            throw new KourierException("The turn policy settled the thread without a recommendation.");
        }
        List<Commit> ordered = KourierFile.order(commits);
        Commit launch = ordered.getFirst();
        KourierView view = KourierView.of(ordered);
        Set<UUID> sideLoggedIds = new HashSet<>();
        for (KourierView.Entry close : roundCloses(view)) {
            sideLoggedIds.addAll(uuids(close.field(ROUND_CLOSE, "Side-logged bundles")));
        }
        for (Round.SideLogged refused : round.sideLogged()) {
            sideLoggedIds.add(refused.bundle().id());
        }

        List<UUID> settled = new ArrayList<>();
        UUID current = preferred.getFirst();
        UUID chosen;
        while (true) {
            if (settled.contains(current)) {
                throw new KourierException("The concessions on " + current + " form a cycle.");
            }
            KourierView.Entry recommendation = countedRecommendation(view, current, sideLoggedIds);
            settled.addFirst(current);
            if (!KourierTerm.CONCEDE_MOVE.id().equals(
                    Ids.uuid(recommendation.field(RECOMMENDATION, "Dialog move").getPublicId()))) {
                chosen = Ids.uuid(recommendation.field(RECOMMENDATION, "Recommended value").getPublicId());
                break;
            }
            current = recommendation.referencedComponent();
        }

        builder.semantic(MailKourier.singleton(kourier, "disposition"), KourierPattern.KOURIER_DISPOSITION,
                kourier, KourierTerm.THREAD_SETTLED.id(), chosen, settled);
        for (KourierView.Entry request : outstandingRequests(view, launch)) {
            UUID topic = Ids.uuid(request.field(REQUEST, "Request topic").getPublicId());
            UUID performance = MailKourier.performanceId(request.semantic());
            builder.semantic(request.semantic(), REQUEST, kourier,
                            topic, request.field(REQUEST, "ANF statement tree").getDiTree(),
                            KourierTerm.REQUEST_SATISFIED.id(), "")
                    .semantic(performance, KourierPattern.KOURIER_PERFORMANCE, request.semantic(),
                            MailKourier.performanceTree(performance, topic, chosen));
        }
    }

    private void closeUnsettled(CommitBuilder builder, UUID kourier, List<Commit> commits) {
        List<Commit> ordered = KourierFile.order(commits);
        Commit launch = ordered.getFirst();
        KourierView view = KourierView.of(ordered);
        builder.semantic(MailKourier.singleton(kourier, "disposition"), KourierPattern.KOURIER_DISPOSITION,
                kourier, KourierTerm.THREAD_CLOSED_UNSETTLED.id(), KourierTerm.NO_DISPOSITION_CHOSEN.id(),
                List.of());
        for (KourierView.Entry request : outstandingRequests(view, launch)) {
            builder.semantic(request.semantic(), REQUEST, kourier,
                    Ids.uuid(request.field(REQUEST, "Request topic").getPublicId()),
                    request.field(REQUEST, "ANF statement tree").getDiTree(),
                    KourierTerm.REQUEST_UNSATISFIABLE.id(), CLOSED_UNSETTLED_REASON);
        }
    }

    /** Whether the kernel takes an entry as it stands: the launch commit's and its own. */
    private boolean stands(KourierView.Entry entry, Commit launch) {
        return entry.commit().equals(launch.id()) || entry.author().equals(station());
    }

    private List<KourierView.Entry> outstandingRequests(KourierView view, Commit launch) {
        List<KourierView.Entry> result = new ArrayList<>();
        for (KourierView.Entry latest : view.latest(REQUEST)) {
            KourierView.Entry standing = null;
            for (KourierView.Entry version : view.history(latest.semantic())) {
                if (version.patternId().equals(REQUEST.id()) && stands(version, launch)) {
                    standing = version;
                }
            }
            if (standing != null && KourierTerm.REQUEST_OUTSTANDING.id().equals(
                    Ids.uuid(standing.field(REQUEST, "Request state").getPublicId()))) {
                result.add(standing);
            }
        }
        return result;
    }

    private List<KourierView.Entry> roundCloses(KourierView view) {
        List<KourierView.Entry> result = new ArrayList<>();
        for (KourierView.Entry latest : view.latest(ROUND_CLOSE)) {
            KourierView.Entry own = null;
            for (KourierView.Entry version : view.history(latest.semantic())) {
                if (version.patternId().equals(ROUND_CLOSE.id()) && version.author().equals(station())) {
                    own = version;
                }
            }
            if (own != null) {
                result.add(own);
            }
        }
        return result;
    }

    /** Whether the envelope the launch commit wrote names this kernel's turn policy. */
    private boolean governs(KourierView view, Commit launch) {
        for (KourierView.Entry version : view.history(launch.kourier())) {
            if (version.commit().equals(launch.id())
                    && version.patternId().equals(KourierPattern.KOURIER_ENVELOPE.id())) {
                return policy.policy().equals(Ids.uuid(
                        version.field(KourierPattern.KOURIER_ENVELOPE, "Governing policy").getPublicId()));
            }
        }
        throw new KourierException("The launch commit writes the kourier's envelope.");
    }

    private Optional<Set<UUID>> admissibleMoves(UUID author, List<UUID> topics) {
        Set<UUID> moves = null;
        for (UUID topic : topics) {
            for (CapabilityRegistry.Capability capability : registry.stationsFor(topic)) {
                if (capability.station().equals(author)) {
                    if (moves == null) {
                        moves = new HashSet<>();
                    }
                    moves.addAll(capability.admissibleMoves());
                }
            }
        }
        return Optional.ofNullable(moves);
    }

    private static UUID dialogMove(SemanticChronology recommendation) {
        return Ids.uuid(recommendation.getSemanticVersions(0)
                .getFields(RECOMMENDATION.indexOf("Dialog move")).getPublicId());
    }

    private static boolean isRecommendation(KourierView view, UUID semantic) {
        for (KourierView.Entry version : view.history(semantic)) {
            if (version.patternId().equals(RECOMMENDATION.id())) {
                return true;
            }
        }
        return false;
    }

    private static boolean readRecommendation(KourierView view, UUID semantic, Set<UUID> read,
                                              Set<UUID> sideLoggedIds) {
        for (KourierView.Entry version : view.history(semantic)) {
            if (version.patternId().equals(RECOMMENDATION.id()) && read.contains(version.commit())
                    && !sideLoggedIds.contains(version.commit())) {
                return true;
            }
        }
        return false;
    }

    private static KourierView.Entry countedRecommendation(KourierView view, UUID semantic,
                                                           Set<UUID> sideLoggedIds) {
        KourierView.Entry counted = null;
        for (KourierView.Entry version : view.history(semantic)) {
            if (version.patternId().equals(RECOMMENDATION.id()) && !sideLoggedIds.contains(version.commit())) {
                counted = version;
            }
        }
        if (counted == null) {
            throw new KourierException("The turn policy settled on " + semantic
                    + ", which is not a recommendation that counts.");
        }
        return counted;
    }

    private static Set<UUID> ancestors(Commit bundle, Map<UUID, Commit> byId) {
        Set<UUID> seen = new HashSet<>();
        Deque<UUID> pending = new ArrayDeque<>(bundle.priors());
        while (!pending.isEmpty()) {
            UUID id = pending.pop();
            if (seen.add(id)) {
                pending.addAll(byId.get(id).priors());
            }
        }
        return seen;
    }

    private static List<UUID> ids(List<Commit> commits) {
        List<UUID> ids = new ArrayList<>();
        for (Commit commit : commits) {
            ids.add(commit.id());
        }
        return ids;
    }

    private static List<UUID> uuids(Field idList) {
        List<UUID> ids = new ArrayList<>();
        for (PublicId id : idList.getPublicIds().getPublicIdsList()) {
            ids.add(Ids.uuid(id));
        }
        return ids;
    }
}
