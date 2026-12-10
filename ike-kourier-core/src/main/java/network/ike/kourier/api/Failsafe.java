package network.ike.kourier.api;

import network.ike.kourier.Commit;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Remembers what a service sent and says what to send again. Workstream: scp transport and
 * failsafe.
 *
 * <p>A service that sent a kourier with its own signed commit as a head waits for a later
 * commit by another service that names that head among its prior commits, directly or through
 * other commits. If none arrives within the timeout, the service sends the same kourier file
 * again. It never writes a new commit to do so, so a resend is always a duplicate to a station
 * that already has it.
 */
public interface Failsafe {

    /**
     * One delivery to repeat.
     *
     * @param kourier the kourier's UUID
     * @param head    the STAMP UUID of the service's last signed head
     * @param locator the Delivery locator it was sent to
     * @param attempt the number of this attempt, from two
     */
    record Resend(UUID kourier, UUID head, String locator, int attempt) {
    }

    /**
     * Records that a kourier was delivered with one of the service's own commits as a head.
     *
     * @param kourier the kourier's UUID
     * @param head    the STAMP UUID of the service's signed head
     * @param locator the Delivery locator it was sent to
     * @param at      when it was delivered
     */
    void sent(UUID kourier, UUID head, String locator, Instant at);

    /**
     * Tells the failsafe the commits a kourier now has. A head that a later commit by another
     * service descends from is acknowledged and is not sent again. A kourier whose requests are
     * all satisfied or unsatisfiable is at rest and is not sent again.
     *
     * @param commits the kourier's commits
     */
    void observed(Collection<Commit> commits);

    /**
     * The deliveries whose timeout has passed without acknowledgement. The wait doubles with
     * each attempt, up to a ceiling.
     *
     * @param now the current time
     * @return the deliveries to repeat
     */
    List<Resend> due(Instant now);
}
