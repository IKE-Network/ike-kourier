package network.ike.kourier.runner;

import network.ike.kourier.api.KourierNode.Receipt;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * What one pass of a {@link StationRunner} did.
 *
 * @param now           the time the pass was given
 * @param takenIn       the deliveries taken in from the node's delivery folder
 * @param launched      the kouriers the launchers added a commit to
 * @param contributions the commits by this node's stations that the node accepted, in the order
 *                      they were accepted
 * @param heldForQuiet  the kouriers whose closing stations were not run because the node had
 *                      accepted a commit into the kourier within the quiet period
 * @param deliveries    the first deliveries of a kourier file to another node that succeeded
 * @param resends       the deliveries the failsafe repeated
 * @param failures      what went wrong, each of which the pass went on after
 */
public record PassReport(Instant now, List<TakenIn> takenIn, List<UUID> launched,
                         List<Contribution> contributions, List<UUID> heldForQuiet,
                         List<Delivery> deliveries, List<Delivery> resends, List<Failure> failures) {

    /**
     * One delivery taken in.
     *
     * @param name    the delivery's name: for a file node, the file's name in the delivery folder
     * @param receipt what accepting it did, or empty when it was refused
     * @param refusal why it was refused, or the empty string when it was accepted
     */
    public record TakenIn(String name, Optional<Receipt> receipt, String refusal) {
    }

    /**
     * One commit by a station on this node that the node accepted.
     *
     * @param phase   the phase the station ran in
     * @param station the station
     * @param kourier the kourier
     * @param commit  the commit's STAMP UUID
     */
    public record Contribution(Phase phase, UUID station, UUID kourier, UUID commit) {
    }

    /**
     * One kourier file sent to a delivery locator.
     *
     * @param kourier the kourier
     * @param locator the delivery locator
     * @param head    the STAMP UUID of the last head of the file by a station on this node, or of
     *                the file's last head when no head is by a station on this node
     * @param attempt one for a first delivery, and from two for a resend
     */
    public record Delivery(UUID kourier, String locator, UUID head, int attempt) {
    }

    /** Where in a pass something went wrong. */
    public enum Stage {
        /** Taking in the waiting deliveries failed as a whole. */
        INTAKE,
        /** A launcher threw. */
        LAUNCH,
        /** A station threw when it was shown a kourier. */
        STATION,
        /** The node refused or could not store a station's commit. */
        ACCEPT,
        /** A kourier file could not be delivered to a locator. */
        DELIVERY,
        /** A resend could not be delivered. */
        RESEND
    }

    /**
     * One thing that went wrong.
     *
     * @param stage   where in the pass
     * @param station the station concerned, when there is one
     * @param kourier the kourier concerned, when there is one
     * @param message the exception's message, or its class name when it has none
     */
    public record Failure(Stage stage, Optional<UUID> station, Optional<UUID> kourier, String message) {
    }

    /**
     * Makes a report, copying its lists.
     */
    public PassReport {
        takenIn = List.copyOf(takenIn);
        launched = List.copyOf(launched);
        contributions = List.copyOf(contributions);
        heldForQuiet = List.copyOf(heldForQuiet);
        deliveries = List.copyOf(deliveries);
        resends = List.copyOf(resends);
        failures = List.copyOf(failures);
    }

    /**
     * Whether the pass left the node as it found it and sent nothing: no delivery taken in was
     * new, no launcher and no station added a commit, and no file was delivered or sent again.
     * Failures and kouriers held for the quiet period do not make a pass busy, because a second
     * pass at the same time would do no more for them.
     *
     * @return true when a further pass at the same time would do nothing
     */
    public boolean quiet() {
        for (TakenIn taken : takenIn) {
            if (taken.receipt().isPresent() && taken.receipt().get() == Receipt.ACCEPTED) {
                return false;
            }
        }
        return launched.isEmpty() && contributions.isEmpty() && deliveries.isEmpty() && resends.isEmpty();
    }
}
