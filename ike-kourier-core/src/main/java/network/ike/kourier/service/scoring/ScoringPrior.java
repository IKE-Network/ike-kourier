package network.ike.kourier.service.scoring;

import network.ike.kourier.KourierException;
import network.ike.kourier.KourierTerm;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * What the scoring service assumes before it has seen any settled kourier: for each mail
 * disposition, the chance the owner would accept it, and how many settled kouriers that
 * assumption is worth.
 *
 * <p>The prior is part of what the service was made with, like its key and its history. Two
 * services made with the same prior and the same history write the same commits.
 */
public final class ScoringPrior {

    /**
     * The mail dispositions the service chooses among, in the order a tie is broken: the
     * earlier one wins.
     */
    public static final List<KourierTerm> DISPOSITIONS = List.of(
            KourierTerm.ARCHIVE_MAIL, KourierTerm.REPLY_NEEDED, KourierTerm.DEFER_MAIL,
            KourierTerm.DELEGATE_MAIL, KourierTerm.UNSUBSCRIBE_FROM_LIST, KourierTerm.MARK_AS_JUNK,
            KourierTerm.KEEP_IN_INBOX);

    private final Map<KourierTerm, Double> probabilities;
    private final double strength;

    private ScoringPrior(Map<KourierTerm, Double> probabilities, double strength) {
        this.probabilities = probabilities;
        this.strength = strength;
    }

    /**
     * The prior that favours no disposition: each of the seven has probability one in seven,
     * and the prior is worth seven settled kouriers, one for each disposition. With this prior
     * the service's score is add-one smoothing: the count for the disposition plus one, over
     * the count for all dispositions plus seven.
     *
     * @return the uniform prior
     */
    public static ScoringPrior uniform() {
        return of(Map.of(), DISPOSITIONS.size());
    }

    /**
     * A prior with stated probabilities. A disposition that is not named takes an equal share
     * of the probability the named ones leave.
     *
     * @param stated   the probability of each named mail disposition, each from zero to one and
     *                 together no more than one
     * @param strength the number of settled kouriers the prior is worth, more than zero: after
     *                 that many settled kouriers the history and the prior weigh the same
     * @return the prior
     * @throws KourierException if a named concept is not a mail disposition, a probability is
     *                          out of range, the probabilities exceed one, every disposition is
     *                          named and they do not add up to one, or the strength is not
     *                          more than zero
     */
    public static ScoringPrior of(Map<KourierTerm, Double> stated, double strength) {
        if (!(strength > 0) || Double.isInfinite(strength)) {
            throw new KourierException("A prior is worth more than zero settled kouriers.");
        }
        double sum = 0;
        for (Map.Entry<KourierTerm, Double> entry : stated.entrySet()) {
            double probability = entry.getValue();
            if (!DISPOSITIONS.contains(entry.getKey())) {
                throw new KourierException(entry.getKey().termName() + " is not a mail disposition.");
            }
            if (!(probability >= 0 && probability <= 1)) {
                throw new KourierException("A probability is from zero to one, not " + probability);
            }
            sum += probability;
        }
        int unnamed = DISPOSITIONS.size() - stated.size();
        double tolerance = 1e-9;
        if (sum > 1 + tolerance || (unnamed == 0 && sum < 1 - tolerance)) {
            throw new KourierException("The probabilities of a prior add up to one, not " + sum);
        }
        double share = unnamed == 0 ? 0 : Math.max(0, 1 - sum) / unnamed;
        Map<KourierTerm, Double> probabilities = new EnumMap<>(KourierTerm.class);
        for (KourierTerm disposition : DISPOSITIONS) {
            Double named = stated.get(disposition);
            probabilities.put(disposition, named == null ? share : named);
        }
        return new ScoringPrior(probabilities, strength);
    }

    /**
     * The chance, before any history, that the owner would accept a disposition.
     *
     * @param disposition a mail disposition
     * @return the probability, from zero to one
     * @throws KourierException if the concept is not a mail disposition
     */
    public double probability(KourierTerm disposition) {
        Double probability = probabilities.get(disposition);
        if (probability == null) {
            throw new KourierException(disposition.termName() + " is not a mail disposition.");
        }
        return probability;
    }

    /**
     * The number of settled kouriers the prior is worth.
     *
     * @return the strength, more than zero
     */
    public double strength() {
        return strength;
    }

    /**
     * Finds the mail disposition with a UUID.
     *
     * @param concept a concept's UUID
     * @return the mail disposition, or empty when the concept is not one
     */
    public static Optional<KourierTerm> disposition(UUID concept) {
        for (KourierTerm disposition : DISPOSITIONS) {
            if (disposition.id().equals(concept)) {
                return Optional.of(disposition);
            }
        }
        return Optional.empty();
    }
}
