package network.ike.kourier.api;

import network.ike.kourier.ServiceKey;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The services a station knows: what each handles, how to reach it, and its key. Workstream:
 * capability registry.
 *
 * <p>The registry is read from Service capability and Service key semantics. A service does not
 * discover other services. The station matches a kourier's outstanding requests to services here.
 */
public interface CapabilityRegistry extends ServiceKeys {

    /**
     * One Service capability semantic, with its fields in order.
     *
     * @param service             the service concept
     * @param handledTopic        the request topic the service handles
     * @param admissibleMoves     the dialog moves the service may make
     * @param matchPriority       the service's order of preference, lower first
     * @param deliveryLocator     where kouriers for the service are delivered
     * @param readsContent        whether the service is granted the content key of the kouriers
     *                            it handles
     * @param coordinateSignature the view the service computes with
     */
    record Capability(UUID service, UUID handledTopic, Set<UUID> admissibleMoves, long matchPriority,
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
     * The services that handle a request topic or a broader one, most preferred first.
     *
     * @param requestTopic the topic of an outstanding request
     * @return the matching capabilities, by match priority and then service UUID
     */
    List<Capability> servicesFor(UUID requestTopic);

    /**
     * The current keys of the services that are granted the content of a kourier with a
     * request topic: every service that handles the topic and whose capability reads content.
     *
     * @param requestTopic the request's topic concept
     * @return the published keys to grant the content key to, in match order
     */
    List<ServiceKey> readersFor(UUID requestTopic);
}
