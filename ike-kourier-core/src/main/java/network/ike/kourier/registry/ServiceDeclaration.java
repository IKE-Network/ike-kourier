package network.ike.kourier.registry;

import network.ike.kourier.Ids;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * What a registry file declares about one service for one topic: the values of one Service
 * capability semantic on the service concept. A service that handles two topics has two
 * declarations.
 *
 * @param service             the service concept's UUID
 * @param serviceKind         the concept that says which sort of service it is, such as the
 *                            Language service concept
 * @param handledTopic        the request topic the service handles
 * @param admissibleMoves     the dialog moves the service may make
 * @param matchPriority       the service's order of preference, lower first
 * @param deliveryLocator     where kouriers for the service are delivered
 * @param readsContent        whether the service is granted the content key of the kouriers it
 *                            handles
 * @param coordinateSignature the view the service computes with
 */
public record ServiceDeclaration(UUID service, UUID serviceKind, UUID handledTopic, Set<UUID> admissibleMoves,
                                 long matchPriority, String deliveryLocator, boolean readsContent,
                                 String coordinateSignature) {

    /**
     * Checks that every value is present and copies the moves.
     *
     * @throws NullPointerException if a value is missing
     */
    public ServiceDeclaration {
        Objects.requireNonNull(service, "service");
        Objects.requireNonNull(serviceKind, "serviceKind");
        Objects.requireNonNull(handledTopic, "handledTopic");
        Objects.requireNonNull(deliveryLocator, "deliveryLocator");
        Objects.requireNonNull(coordinateSignature, "coordinateSignature");
        admissibleMoves = Set.copyOf(admissibleMoves);
    }

    /**
     * The UUID of the Service capability semantic this declaration is written as: derived from
     * the service and the handled topic, so that every station computes the same one and a later
     * registry file writes a new version of the same semantic.
     *
     * @return the Service capability semantic's UUID
     */
    public UUID capabilitySemantic() {
        return Ids.t5(service, "service-capability|" + handledTopic);
    }
}
