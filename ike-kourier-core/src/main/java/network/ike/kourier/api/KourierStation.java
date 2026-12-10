package network.ike.kourier.api;

import network.ike.kourier.Commit;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * A place kouriers are kept. Workstreams: the file-based station and the Postgres station implement
 * this; the inbox, the chain viewer, the services and the replay harness read through it.
 *
 * <p>A station keeps, for each kourier, the union of every commit it has accepted. It never drops
 * or rewrites a commit.
 */
public interface KourierStation {

    /** What accepting a delivery did. */
    enum Receipt {
        /** At least one commit was new. It is now kept. */
        ACCEPTED,
        /** Every commit was already kept. Nothing changed. */
        DUPLICATE
    }

    /**
     * Accepts a delivered kourier file. The station verifies the whole kourier, merges its commits
     * with those it has, and makes the result durable before it returns. Either every new
     * commit is kept or none is. Accepting the same bytes again returns
     * {@link Receipt#DUPLICATE}.
     *
     * @param kourierFile the bytes of a kourier file
     * @return what the delivery did
     * @throws network.ike.kourier.KourierException if verification fails. The station keeps the
     *         refused bytes in its dead-letter area and changes nothing else.
     */
    Receipt accept(byte[] kourierFile);

    /**
     * The commits of a kourier, in canonical order.
     *
     * @param kourier the kourier's UUID
     * @return the commits, or empty when the station has no such kourier
     */
    Optional<List<Commit>> commits(UUID kourier);

    /**
     * Every kourier the station keeps.
     *
     * @return the kouriers' UUIDs
     */
    List<UUID> kouriers();

    /**
     * Registers a listener that is told the UUID of a kourier each time a delivery adds a
     * commit to it.
     *
     * @param listener the listener
     */
    void onChange(Consumer<UUID> listener);
}
