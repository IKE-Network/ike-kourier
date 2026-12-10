package network.ike.kourier.policy;

import dev.ikm.tinkar.schema.Field;
import dev.ikm.tinkar.schema.PublicId;
import dev.ikm.tinkar.schema.SemanticChronology;
import dev.ikm.tinkar.schema.TinkarMsg;
import network.ike.kourier.Commit;
import network.ike.kourier.Ids;
import network.ike.kourier.KourierPattern;
import network.ike.kourier.KourierTerm;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * The plain facts of one round, read from its commits for the rules.
 *
 * <p>The facts are the same whatever the order of the bundles: the bundles are read in canonical
 * order, and the recommendations are listed by semantic UUID. Only fields written in the clear
 * are read. The Grounds text field is encrypted and is never touched.
 *
 * @param round           the round as a whole
 * @param bundles         one fact for each bundle, in canonical order
 * @param recommendations one fact for each recommendation written in the round, by semantic UUID
 */
public record RoundFacts(RoundFact round, List<BundleFact> bundles, List<RecommendationFact> recommendations) {

    private static final KourierPattern RECOMMENDATION = KourierPattern.RECOMMENDATION;
    private static final KourierPattern SCORE = KourierPattern.RECOMMENDATION_SCORE;
    private static final Comparator<UUID> BY_BYTES = (a, b) -> Arrays.compareUnsigned(Ids.raw(a), Ids.raw(b));
    private static final Comparator<Commit> CANONICAL = Comparator.comparingLong(Commit::time)
            .thenComparing(Commit::id, BY_BYTES);

    /**
     * Creates the facts of a round with unmodifiable lists.
     *
     * @param round           the round as a whole
     * @param bundles         one fact for each bundle
     * @param recommendations one fact for each recommendation
     */
    public RoundFacts {
        bundles = List.copyOf(bundles);
        recommendations = List.copyOf(recommendations);
    }

    /** What one Recommendation semantic says in the clear, before the round's tallies. */
    private record Move(UUID semantic, UUID service, UUID move, UUID operation, UUID value, UUID target,
                        List<UUID> superseded) {

        private String key() {
            return target + "|" + move + "|" + operation + "|" + value;
        }
    }

    /**
     * Reads the facts of a round.
     *
     * @param commits  the kourier's commits before the round's bundles
     * @param bundles  the legal bundles of the round, in any order
     * @param curators the curator services: a bundle by one of them that only concedes is the
     *                 curator's concession
     * @return the facts
     */
    public static RoundFacts of(Collection<Commit> commits, Collection<Commit> bundles, Set<UUID> curators) {
        Map<UUID, Commit> distinct = new HashMap<>();
        for (Commit bundle : bundles) {
            distinct.putIfAbsent(bundle.id(), bundle);
        }
        List<Commit> round = new ArrayList<>(distinct.values());
        round.sort(CANONICAL);

        Map<UUID, Move> moves = new TreeMap<>(BY_BYTES);
        List<BundleFact> bundleFacts = new ArrayList<>();
        for (Commit bundle : round) {
            int written = 0;
            int conceded = 0;
            int retracted = 0;
            for (SemanticChronology semantic : semantics(bundle, RECOMMENDATION)) {
                Move move = move(semantic, bundle.author());
                moves.putIfAbsent(move.semantic(), move);
                written++;
                if (move.move().equals(KourierTerm.CONCEDE_MOVE.id())) {
                    conceded++;
                }
                if (move.move().equals(KourierTerm.RETRACT_MOVE.id())) {
                    retracted++;
                }
            }
            bundleFacts.add(new BundleFact(bundle.id(), bundle.author(),
                    curators.contains(bundle.author()) && written > 0 && conceded == written,
                    curators.contains(bundle.author()) && written > 0 && retracted == written));
        }

        Set<UUID> withdrawn = new HashSet<>();
        for (Move move : moves.values()) {
            if (move.move().equals(KourierTerm.RETRACT_MOVE.id())) {
                withdrawIfOwn(moves, move.service(), move.target(), withdrawn);
            }
            for (UUID superseded : move.superseded()) {
                withdrawIfOwn(moves, move.service(), superseded, withdrawn);
            }
        }

        Map<String, Set<UUID>> agreeing = new HashMap<>();
        for (Move move : moves.values()) {
            if (standing(move, withdrawn)) {
                agreeing.computeIfAbsent(move.key(), key -> new HashSet<>()).add(move.service());
            }
        }

        List<Commit> all = new ArrayList<>(commits);
        all.addAll(round);
        Map<UUID, Float> scores = scores(all);

        List<RecommendationFact> recommendations = new ArrayList<>();
        for (Move move : moves.values()) {
            boolean standing = standing(move, withdrawn);
            recommendations.add(new RecommendationFact(move.semantic(), move.service(), move.move(),
                    move.operation(), move.value(), move.target(), curators.contains(move.service()), standing,
                    standing ? agreeing.get(move.key()).size() : 0,
                    scores.getOrDefault(move.semantic(), RecommendationFact.UNSCORED)));
        }
        return new RoundFacts(new RoundFact(round.size(), standingAssertions(all, curators)), bundleFacts,
                recommendations);
    }

    /**
     * The number of Assert moves in the whole kourier that still stand. A move in a bundle that
     * a Round close lists as side-logged does not count, neither as an assertion nor as a
     * withdrawal. An assertion is withdrawn when its own service or a curator service retracts
     * it, or when its own service supersedes it.
     */
    private static int standingAssertions(List<Commit> all, Set<UUID> curators) {
        Set<UUID> sideLogged = new HashSet<>();
        for (Commit commit : all) {
            for (SemanticChronology close : semantics(commit, KourierPattern.ROUND_CLOSE)) {
                for (PublicId id : close.getSemanticVersions(0)
                        .getFields(KourierPattern.ROUND_CLOSE.indexOf("Side-logged bundles")).getPublicIds()
                        .getPublicIdsList()) {
                    sideLogged.add(Ids.uuid(id));
                }
            }
        }
        Map<UUID, Move> moves = new HashMap<>();
        for (Commit commit : all) {
            if (sideLogged.contains(commit.id())) {
                continue;
            }
            for (SemanticChronology semantic : semantics(commit, RECOMMENDATION)) {
                Move move = move(semantic, commit.author());
                moves.putIfAbsent(move.semantic(), move);
            }
        }
        Set<UUID> withdrawn = new HashSet<>();
        for (Move move : moves.values()) {
            if (move.move().equals(KourierTerm.RETRACT_MOVE.id())) {
                Move target = moves.get(move.target());
                if (target != null && (target.service().equals(move.service())
                        || curators.contains(move.service()))) {
                    withdrawn.add(move.target());
                }
            }
            for (UUID superseded : move.superseded()) {
                withdrawIfOwn(moves, move.service(), superseded, withdrawn);
            }
        }
        int standing = 0;
        for (Move move : moves.values()) {
            if (move.move().equals(KourierTerm.ASSERT_MOVE.id()) && !withdrawn.contains(move.semantic())) {
                standing++;
            }
        }
        return standing;
    }

    private static boolean standing(Move move, Set<UUID> withdrawn) {
        return !move.move().equals(KourierTerm.RETRACT_MOVE.id()) && !withdrawn.contains(move.semantic());
    }

    private static void withdrawIfOwn(Map<UUID, Move> moves, UUID service, UUID recommendation, Set<UUID> withdrawn) {
        Move own = moves.get(recommendation);
        if (own != null && own.service().equals(service)) {
            withdrawn.add(recommendation);
        }
    }

    private static Move move(SemanticChronology semantic, UUID service) {
        List<Field> fields = semantic.getSemanticVersions(0).getFieldsList();
        List<UUID> superseded = new ArrayList<>();
        for (PublicId id : fields.get(RECOMMENDATION.indexOf("Superseded recommendations")).getPublicIds()
                .getPublicIdsList()) {
            superseded.add(Ids.uuid(id));
        }
        return new Move(Ids.uuid(semantic.getPublicId()), service,
                concept(fields, RECOMMENDATION, "Dialog move"),
                concept(fields, RECOMMENDATION, "Recommended operation"),
                concept(fields, RECOMMENDATION, "Recommended value"),
                Ids.uuid(semantic.getReferencedComponentPublicId()), superseded);
    }

    /**
     * The highest Calibrated probability score of each scored recommendation. A score semantic
     * written more than once counts at its latest version.
     */
    private static Map<UUID, Float> scores(List<Commit> commits) {
        Map<UUID, SemanticChronology> latest = new HashMap<>();
        for (Commit commit : commits) {
            for (SemanticChronology semantic : semantics(commit, SCORE)) {
                latest.put(Ids.uuid(semantic.getPublicId()), semantic);
            }
        }
        Map<UUID, Float> scores = new HashMap<>();
        for (SemanticChronology semantic : latest.values()) {
            List<Field> fields = semantic.getSemanticVersions(0).getFieldsList();
            if (concept(fields, SCORE, "Score kind").equals(KourierTerm.CALIBRATED_PROBABILITY.id())) {
                scores.merge(Ids.uuid(semantic.getReferencedComponentPublicId()),
                        fields.get(SCORE.indexOf("Score value")).getFloatValue(), Math::max);
            }
        }
        return scores;
    }

    private static UUID concept(List<Field> fields, KourierPattern pattern, String meaningName) {
        return Ids.uuid(fields.get(pattern.indexOf(meaningName)).getPublicId());
    }

    private static List<SemanticChronology> semantics(Commit commit, KourierPattern pattern) {
        List<SemanticChronology> result = new ArrayList<>();
        for (TinkarMsg record : commit.records()) {
            if (record.hasSemanticChronology() && Ids.uuid(record.getSemanticChronology()
                    .getPatternForSemanticPublicId()).equals(pattern.id())) {
                result.add(record.getSemanticChronology());
            }
        }
        return result;
    }
}
