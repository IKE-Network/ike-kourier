package network.ike.kourier.api;

import network.ike.kourier.ServiceKey;

import java.util.UUID;

/**
 * Where a station keeps the private keys of the services that run on it. Workstream: service keys.
 *
 * <p>A private key never leaves the station that generated it and is never written into a synced
 * folder, a kourier or a registry file.
 */
public interface KeyVault {

    /**
     * The current keys of a service that runs on this station: the key it signs with and the key
     * it opens content grants with.
     *
     * @param service the service concept's UUID
     * @return the keys, with their private halves
     * @throws network.ike.kourier.KourierException if the service has no key on this station
     */
    ServiceKey serviceKey(UUID service);

    /**
     * Replaces a service's keys with new ones. The caller publishes the new Service key
     * semantic, whose Prior service keys field names the old one, in a commit signed with the
     * old key.
     *
     * @param service the service concept's UUID
     * @return the new keys, with their private halves
     */
    ServiceKey rotate(UUID service);
}
