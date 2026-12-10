package network.ike.kourier.transport;

import network.ike.kourier.Commit;
import network.ike.kourier.KourierFile;
import network.ike.kourier.KourierView;
import network.ike.kourier.api.Failsafe;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * The failsafe of rules D2 and D7, held in memory.
 *
 * <p>For each kourier and locator it remembers the service's last signed head and when it was
 * last sent. The head is due again five minutes after it was sent, then ten minutes after that
 * resend, then twenty, forty, and every hour from then on. A delivery returned by
 * {@link #due(Instant)} is taken as sent again at that instant, so the caller resends the same
 * file and need not call {@link #sent} again.
 *
 * <p>The failsafe stops for a head when {@link #observed} sees a commit by another service that
 * descends from it, or sees that the kourier has no outstanding request.
 *
 * <p>It takes every time as an argument and reads no clock, so a test steps time by passing
 * later instants. It is safe for use by several threads.
 */
public final class ResendFailsafe implements Failsafe {

    /** The wait before the first resend: five minutes. */
    public static final Duration FIRST_WAIT = Duration.ofMinutes(5);

    /** The longest wait between resends: one hour. */
    public static final Duration LONGEST_WAIT = Duration.ofHours(1);

    private record Key(UUID kourier, String locator) {
    }

    private static final class Waiting {
        private final UUID head;
        private Instant lastSent;
        private int attempts = 1;

        private Waiting(UUID head, Instant lastSent) {
            this.head = head;
            this.lastSent = lastSent;
        }
    }

    private final Duration firstWait;
    private final Duration longestWait;
    private final Map<Key, Waiting> waiting = new LinkedHashMap<>();

    /**
     * Creates the failsafe with the contract's waits: five minutes, doubling to one hour.
     */
    public ResendFailsafe() {
        this(FIRST_WAIT, LONGEST_WAIT);
    }

    /**
     * Creates the failsafe with other waits.
     *
     * @param firstWait   the wait before the first resend
     * @param longestWait the ceiling the doubling wait stops at
     */
    public ResendFailsafe(Duration firstWait, Duration longestWait) {
        this.firstWait = Objects.requireNonNull(firstWait, "firstWait");
        this.longestWait = Objects.requireNonNull(longestWait, "longestWait");
        if (firstWait.isZero() || firstWait.isNegative() || longestWait.compareTo(firstWait) < 0) {
            throw new IllegalArgumentException("The first wait is positive and no longer than the longest wait.");
        }
    }

    /**
     * Records a delivery. A new head for a kourier and locator replaces the head recorded
     * before and starts again from the first wait. The same head again changes nothing, so the
     * schedule of a head is not reset by its own resends.
     *
     * @param kourier the kourier's UUID
     * @param head    the STAMP UUID of the service's signed head
     * @param locator the Delivery locator it was sent to
     * @param at      when it was delivered
     */
    @Override
    public synchronized void sent(UUID kourier, UUID head, String locator, Instant at) {
        Objects.requireNonNull(head, "head");
        Objects.requireNonNull(at, "at");
        Key key = new Key(Objects.requireNonNull(kourier, "kourier"), Objects.requireNonNull(locator, "locator"));
        Waiting current = waiting.get(key);
        if (current == null || !current.head.equals(head)) {
            waiting.put(key, new Waiting(head, at));
        }
    }

    /**
     * Takes the commits a kourier now has and stops waiting where the wait is over: for every
     * locator when the kourier has no outstanding request, and otherwise for each head that a
     * commit by a service other than the head's author descends from.
     *
     * @param commits the kourier's commits, with their prior commits
     */
    @Override
    public synchronized void observed(Collection<Commit> commits) {
        if (commits.isEmpty()) {
            return;
        }
        List<Commit> ordered = KourierFile.order(commits);
        UUID kourier = ordered.getFirst().kourier();
        boolean atRest = KourierView.of(ordered).outstandingRequests().isEmpty();
        Iterator<Map.Entry<Key, Waiting>> entries = waiting.entrySet().iterator();
        while (entries.hasNext()) {
            Map.Entry<Key, Waiting> entry = entries.next();
            if (entry.getKey().kourier().equals(kourier)
                    && (atRest || acknowledged(ordered, entry.getValue().head))) {
                entries.remove();
            }
        }
    }

    /**
     * The deliveries whose wait has passed. Each one returned is counted as sent again at
     * {@code now}, and its next wait is twice as long, up to the ceiling.
     *
     * @param now the current time
     * @return the deliveries to repeat, with attempt numbers from two
     */
    @Override
    public synchronized List<Resend> due(Instant now) {
        List<Resend> due = new ArrayList<>();
        for (Map.Entry<Key, Waiting> entry : waiting.entrySet()) {
            Waiting sent = entry.getValue();
            if (!now.isBefore(sent.lastSent.plus(waitAfter(sent.attempts)))) {
                sent.attempts++;
                sent.lastSent = now;
                due.add(new Resend(entry.getKey().kourier(), sent.head, entry.getKey().locator(), sent.attempts));
            }
        }
        return due;
    }

    /**
     * Whether a head sent to a locator is still waiting for an answer.
     *
     * @param kourier the kourier's UUID
     * @param head    the STAMP UUID of the head
     * @param locator the Delivery locator it was sent to
     * @return true while the head may be sent again
     */
    public synchronized boolean waiting(UUID kourier, UUID head, String locator) {
        Waiting sent = waiting.get(new Key(kourier, locator));
        return sent != null && sent.head.equals(head);
    }

    /**
     * The wait that follows a number of deliveries: the first wait after one, doubling with each
     * further delivery, up to the ceiling.
     *
     * @param attempts the deliveries made so far, from one
     * @return the wait before the next
     */
    public Duration waitAfter(int attempts) {
        Duration wait = firstWait;
        for (int i = 1; i < attempts && wait.compareTo(longestWait) < 0; i++) {
            wait = wait.multipliedBy(2);
        }
        return wait.compareTo(longestWait) > 0 ? longestWait : wait;
    }

    private static boolean acknowledged(List<Commit> ordered, UUID head) {
        UUID headAuthor = null;
        Set<UUID> descendants = new HashSet<>();
        for (Commit commit : ordered) {
            if (commit.id().equals(head)) {
                headAuthor = commit.author();
                descendants.add(head);
            } else if (headAuthor != null) {
                for (UUID prior : commit.priors()) {
                    if (descendants.contains(prior)) {
                        if (!commit.author().equals(headAuthor)) {
                            return true;
                        }
                        descendants.add(commit.id());
                        break;
                    }
                }
            }
        }
        return false;
    }
}
