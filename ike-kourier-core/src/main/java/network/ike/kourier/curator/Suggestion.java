package network.ike.kourier.curator;

import java.util.Objects;
import java.util.OptionalDouble;
import java.util.UUID;

/**
 * One recommendation that stands on a kourier waiting for the curator, as a person reads it.
 *
 * @param recommendation  the UUID of the Recommendation semantic
 * @param service         the service that made it
 * @param serviceName     the name a person reads for that service
 * @param byCurator       whether the curator made it, as when a person chose a disposition
 * @param disposition     the disposition concept it puts forward
 * @param dispositionName the disposition's name
 * @param probability     the highest Calibrated probability recorded for it, when it was scored
 * @param grounds         the grounds the service gave, empty when it gave none
 */
public record Suggestion(UUID recommendation, UUID service, String serviceName, boolean byCurator, UUID disposition,
                         String dispositionName, OptionalDouble probability, String grounds) {

    /**
     * Checks every value is present.
     *
     * @param recommendation  the recommendation
     * @param service         the service
     * @param serviceName     the service's name
     * @param byCurator       whether the curator made it
     * @param disposition     the disposition
     * @param dispositionName the disposition's name
     * @param probability     the probability
     * @param grounds         the grounds
     */
    public Suggestion {
        Objects.requireNonNull(recommendation, "recommendation");
        Objects.requireNonNull(service, "service");
        Objects.requireNonNull(serviceName, "serviceName");
        Objects.requireNonNull(disposition, "disposition");
        Objects.requireNonNull(dispositionName, "dispositionName");
        Objects.requireNonNull(probability, "probability");
        Objects.requireNonNull(grounds, "grounds");
    }
}
