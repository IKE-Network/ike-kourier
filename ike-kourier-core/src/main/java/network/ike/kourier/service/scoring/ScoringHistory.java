package network.ike.kourier.service.scoring;

import network.ike.kourier.Commit;
import network.ike.kourier.Ids;
import network.ike.kourier.KourierPattern;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.KourierView;
import network.ike.kourier.api.KourierStation;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;

/**
 * The scoring service's declared cache: for each settled mail triage kourier, the list or
 * sender it came from, the disposition it was settled with and whether the owner replied.
 *
 * <p>It is a summary of kouriers and nothing else. It can be thrown away and built again from
 * the same kouriers, and it holds no message content: it is made from the Kourier disposition,
 * the Sender and List identifier fields of the Mail message, and the Mail reply state, all of
 * which are in the clear. A history never changes after it is built, so a service made with it
 * gives the same answer every time.
 */
public final class ScoringHistory {

    /**
     * One settled kourier, as the history keeps it.
     *
     * @param key          the list or sender the message came from
     * @param disposition  the mail disposition the kourier was settled with
     * @param ownerReplied whether the kourier's Mail reply state says the owner replied
     */
    public record Settlement(HistoryKey key, KourierTerm disposition, boolean ownerReplied) {
    }

    private final Map<UUID, Settlement> settlements;

    private ScoringHistory(Map<UUID, Settlement> settlements) {
        this.settlements = Collections.unmodifiableMap(settlements);
    }

    /**
     * A history with no settled kourier in it. Every score made with it is a prior.
     *
     * @return the empty history
     */
    public static ScoringHistory empty() {
        return new ScoringHistory(new TreeMap<>());
    }

    /**
     * Builds the history from kouriers. A kourier is counted when its latest Kourier
     * disposition has the outcome Thread settled and a mail disposition as its chosen
     * disposition, and its Mail message has a sender or a List identifier. Every other kourier
     * is passed over: one still open, one closed unsettled, one that is not about mail. A
     * kourier given twice is counted once.
     *
     * @param kouriers the commits of each kourier, in any order
     * @return the history
     */
    public static ScoringHistory of(Collection<? extends Collection<Commit>> kouriers) {
        Map<UUID, Settlement> settlements = new TreeMap<>();
        for (Collection<Commit> commits : kouriers) {
            if (!commits.isEmpty()) {
                Optional<Settlement> settlement = settlement(KourierView.of(commits));
                if (settlement.isPresent()) {
                    settlements.put(commits.iterator().next().kourier(), settlement.get());
                }
            }
        }
        return new ScoringHistory(settlements);
    }

    /**
     * Builds the history from the kouriers a station holds now. The history is a snapshot: a
     * kourier the station accepts later is not in it.
     *
     * @param station the station
     * @return the history
     */
    public static ScoringHistory of(KourierStation station) {
        List<List<Commit>> kouriers = new ArrayList<>();
        for (UUID kourier : station.kouriers()) {
            station.commits(kourier).ifPresent(kouriers::add);
        }
        return of(kouriers);
    }

    private static Optional<Settlement> settlement(KourierView view) {
        KourierPattern dispositionPattern = KourierPattern.KOURIER_DISPOSITION;
        KourierPattern messagePattern = KourierPattern.MAIL_MESSAGE;
        KourierPattern replyPattern = KourierPattern.MAIL_REPLY_STATE;
        List<KourierView.Entry> dispositions = view.latest(dispositionPattern);
        List<KourierView.Entry> messages = view.latest(messagePattern);
        if (dispositions.isEmpty() || messages.isEmpty()) {
            return Optional.empty();
        }
        KourierView.Entry settled = dispositions.getLast();
        UUID outcome = Ids.uuid(settled.field(dispositionPattern, "Thread outcome").getPublicId());
        if (!outcome.equals(KourierTerm.THREAD_SETTLED.id())) {
            return Optional.empty();
        }
        Optional<KourierTerm> disposition = ScoringPrior.disposition(
                Ids.uuid(settled.field(dispositionPattern, "Chosen disposition").getPublicId()));
        KourierView.Entry message = messages.getFirst();
        Optional<HistoryKey> key = HistoryKey.of(
                message.field(messagePattern, "Sender").getStringValue(),
                message.field(messagePattern, "List identifier").getStringValue());
        if (disposition.isEmpty() || key.isEmpty()) {
            return Optional.empty();
        }
        boolean replied = false;
        for (KourierView.Entry reply : view.latest(replyPattern)) {
            replied = replied || reply.field(replyPattern, "Owner replied").getBooleanValue();
        }
        return Optional.of(new Settlement(key.get(), disposition.get(), replied));
    }

    /**
     * The number of settled kouriers from a list or sender, whatever they were settled with.
     * This is the evidence count of a score for a message from that list or sender.
     *
     * @param key       the list or sender
     * @param excluding a kourier to leave out, so that a kourier is never evidence for its own
     *                  score: the kourier being scored
     * @return the count
     */
    public long settled(HistoryKey key, UUID excluding) {
        long count = 0;
        for (Map.Entry<UUID, Settlement> entry : settlements.entrySet()) {
            if (!entry.getKey().equals(excluding) && entry.getValue().key().equals(key)) {
                count++;
            }
        }
        return count;
    }

    /**
     * The number of settled kouriers from a list or sender that were settled with one
     * disposition.
     *
     * @param key         the list or sender
     * @param disposition the mail disposition
     * @param excluding   a kourier to leave out: the kourier being scored
     * @return the count
     */
    public long settled(HistoryKey key, KourierTerm disposition, UUID excluding) {
        long count = 0;
        for (Map.Entry<UUID, Settlement> entry : settlements.entrySet()) {
            Settlement settlement = entry.getValue();
            if (!entry.getKey().equals(excluding) && settlement.key().equals(key)
                    && settlement.disposition() == disposition) {
                count++;
            }
        }
        return count;
    }

    /**
     * The number of settled kouriers from a list or sender whose message the owner replied to.
     * The history records it for whoever reads the history. The scoring rule of v0 does not
     * use it.
     *
     * @param key       the list or sender
     * @param excluding a kourier to leave out: the kourier being scored
     * @return the count
     */
    public long replied(HistoryKey key, UUID excluding) {
        long count = 0;
        for (Map.Entry<UUID, Settlement> entry : settlements.entrySet()) {
            Settlement settlement = entry.getValue();
            if (!entry.getKey().equals(excluding) && settlement.key().equals(key) && settlement.ownerReplied()) {
                count++;
            }
        }
        return count;
    }

    /**
     * The lists and senders the history has a settled kourier from, in order.
     *
     * @return the keys, lists first, each kind in the order of its values
     */
    public SortedSet<HistoryKey> keys() {
        SortedSet<HistoryKey> keys = new TreeSet<>();
        for (Settlement settlement : settlements.values()) {
            keys.add(settlement.key());
        }
        return keys;
    }

    /**
     * The number of settled kouriers in the history.
     *
     * @return the count
     */
    public int size() {
        return settlements.size();
    }
}
