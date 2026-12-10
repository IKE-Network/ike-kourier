package network.ike.kourier.api;

import network.ike.kourier.StationKey;

import java.util.UUID;

/**
 * Where a node keeps the private keys of the stations that run on it. Workstream: station keys.
 *
 * <p>A private key never leaves the node that generated it and is never written into a synced
 * folder, a kourier or a registry file.
 */
public interface KeyVault {

    /**
     * The current keys of a station that runs on this node: the key it signs with and the key
     * it opens content grants with.
     *
     * @param station the station concept's UUID
     * @return the keys, with their private halves
     * @throws network.ike.kourier.KourierException if the station has no key on this node
     */
    StationKey stationKey(UUID station);

    /**
     * Replaces a station's keys with new ones. The caller publishes the new Station key
     * semantic, whose Prior station keys field names the old one, in a commit signed with the
     * old key.
     *
     * @param station the station concept's UUID
     * @return the new keys, with their private halves
     */
    StationKey rotate(UUID station);
}
