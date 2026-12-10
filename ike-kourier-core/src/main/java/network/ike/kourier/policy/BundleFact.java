package network.ike.kourier.policy;

import java.util.UUID;

/**
 * A fact for the rules: one bundle of the round.
 *
 * @param commit            the bundle's commit, by its STAMP UUID
 * @param service           the service that wrote the bundle
 * @param curatorConcession whether the bundle is the curator's concession: written by a curator
 *                          service, with at least one recommendation, every one a Concede move
 * @param curatorRetraction whether the bundle is the curator's retraction: written by a curator
 *                          service, with at least one recommendation, every one a Retract move
 */
public record BundleFact(UUID commit, UUID service, boolean curatorConcession, boolean curatorRetraction) {
}
