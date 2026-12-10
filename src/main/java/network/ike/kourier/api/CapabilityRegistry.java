package network.ike.kourier.api;

import network.ike.kourier.StationKey;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The stations a node knows: what each handles, how to reach it, and its key. Workstream:
 * capability registry.
 *
 * <p>The registry is read from Station capability and Station key semantics. A station does not
 * discover other stations. The node matches a kourier's outstanding requests to stations here.
 */
public interface CapabilityRegistry extends StationKeys {

    /**
     * One Station capability semantic, with its fields in order.
     *
     * @param station             the station concept
     * @param handledTopic        the request topic the station handles
     * @param admissibleMoves     the dialog moves the station may make
     * @param matchPriority       the station's order of preference, lower first
     * @param deliveryLocator     where kouriers for the station are delivered
     * @param readsContent        whether the station is granted the content key of the kouriers
     *                            it handles
     * @param coordinateSignature the view the station computes with
     */
    record Capability(UUID station, UUID handledTopic, Set<UUID> admissibleMoves, long matchPriority,
                      String deliveryLocator, boolean readsContent, String coordinateSignature) {
    }

    /** Whether one concept is a kind of another, answered by the knowledge base's reasoner. */
    @FunctionalInterface
    interface Subsumption {

        /**
         * Tests whether a concept is the same as, or a kind of, another.
         *
         * @param concept the narrower concept
         * @param ofKind  the broader concept
         * @return true when {@code concept} is {@code ofKind} or a kind of it
         */
        boolean isKindOf(UUID concept, UUID ofKind);
    }

    /**
     * The stations that handle a request topic or a broader one, most preferred first.
     *
     * @param requestTopic the topic of an outstanding request
     * @return the matching capabilities, by match priority and then station UUID
     */
    List<Capability> stationsFor(UUID requestTopic);

    /**
     * The current keys of the stations that are granted the content of a kourier with a
     * request topic: every station that handles the topic and whose capability reads content.
     *
     * @param requestTopic the request's topic concept
     * @return the published keys to grant the content key to, in match order
     */
    List<StationKey> readersFor(UUID requestTopic);
}
