package network.ike.kourier.api;

import network.ike.kourier.StationKey;

import java.util.Optional;
import java.util.UUID;

/**
 * The station keys a node trusts. Verification asks here for the key a seal names.
 *
 * <p>In v0 the trust anchor is a registry file the owner keeps on each node, the way an
 * allowed-signers file is kept. A key that is not in it verifies nothing.
 */
@FunctionalInterface
public interface StationKeys {

    /**
     * Finds a trusted station key.
     *
     * @param keySemantic the UUID of the Station key semantic a seal names
     * @return the key, or empty when the node does not trust such a key
     */
    Optional<StationKey> key(UUID keySemantic);
}
