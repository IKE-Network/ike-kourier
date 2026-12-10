package network.ike.kourier.policy;

import java.util.UUID;

/**
 * A fact for the rules: one bundle of the round.
 *
 * @param commit            the bundle's commit, by its STAMP UUID
 * @param station           the station that wrote the bundle
 * @param curatorConcession whether the bundle is the curator's concession: written by a curator
 *                          station, with at least one recommendation, every one a Concede move
 * @param curatorRetraction whether the bundle is the curator's retraction: written by a curator
 *                          station, with at least one recommendation, every one a Retract move
 */
public record BundleFact(UUID commit, UUID station, boolean curatorConcession, boolean curatorRetraction) {
}
