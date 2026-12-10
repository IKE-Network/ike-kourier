package network.ike.kourier.registry;

import network.ike.kourier.Ids;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * What a registry file declares about one station for one topic: the values of one Station
 * capability semantic on the station concept. A station that handles two topics has two
 * declarations.
 *
 * @param station             the station concept's UUID
 * @param stationKind         the concept that says which sort of station it is, such as the
 *                            Language station concept
 * @param handledTopic        the request topic the station handles
 * @param admissibleMoves     the dialog moves the station may make
 * @param matchPriority       the station's order of preference, lower first
 * @param deliveryLocator     where kouriers for the station are delivered
 * @param readsContent        whether the station is granted the content key of the kouriers it
 *                            handles
 * @param coordinateSignature the view the station computes with
 */
public record StationDeclaration(UUID station, UUID stationKind, UUID handledTopic, Set<UUID> admissibleMoves,
                                 long matchPriority, String deliveryLocator, boolean readsContent,
                                 String coordinateSignature) {

    /**
     * Checks that every value is present and copies the moves.
     *
     * @throws NullPointerException if a value is missing
     */
    public StationDeclaration {
        Objects.requireNonNull(station, "station");
        Objects.requireNonNull(stationKind, "stationKind");
        Objects.requireNonNull(handledTopic, "handledTopic");
        Objects.requireNonNull(deliveryLocator, "deliveryLocator");
        Objects.requireNonNull(coordinateSignature, "coordinateSignature");
        admissibleMoves = Set.copyOf(admissibleMoves);
    }

    /**
     * The UUID of the Station capability semantic this declaration is written as: derived from
     * the station and the handled topic, so that every node computes the same one and a later
     * registry file writes a new version of the same semantic.
     *
     * @return the Station capability semantic's UUID
     */
    public UUID capabilitySemantic() {
        return Ids.t5(station, "station-capability|" + handledTopic);
    }
}
