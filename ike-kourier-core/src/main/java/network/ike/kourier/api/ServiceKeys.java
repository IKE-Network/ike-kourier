package network.ike.kourier.api;

import network.ike.kourier.ServiceKey;

import java.util.Optional;
import java.util.UUID;

/**
 * The service keys a station trusts. Verification asks here for the key a seal names.
 *
 * <p>In v0 the trust anchor is a registry file the owner keeps on each station, the way an
 * allowed-signers file is kept. A key that is not in it verifies nothing.
 */
@FunctionalInterface
public interface ServiceKeys {

    /**
     * Finds a trusted service key.
     *
     * @param keySemantic the UUID of the Service key semantic a seal names
     * @return the key, or empty when the station does not trust such a key
     */
    Optional<ServiceKey> key(UUID keySemantic);
}
