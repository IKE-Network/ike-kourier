package network.ike.kourier.api;

import network.ike.kourier.Commit;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * A participant that reads a kourier and may write one commit on it. Workstreams: scoring,
 * language service, mail adapters, effectors and the kernel each implement this.
 *
 * <p>A service is a pure function of the commits it is shown. It keeps nothing between calls
 * except caches it could rebuild, and it talks to no other service. Shown the same commits
 * again, it returns the same commit, with the same STAMP time.
 */
public interface Service {

    /**
     * The service's identity.
     *
     * @return the service concept's UUID, the STAMP author of its commits
     */
    UUID service();

    /**
     * Reads a kourier and contributes at most one bundle. The commit's prior commits are the
     * heads the service read, and its STAMP time is one millisecond after the latest of them
     * unless the service records an outside event with its own time.
     *
     * @param commits the kourier's commits, in canonical order
     * @return the service's signed commit, or empty when it has nothing to add
     */
    Optional<Commit> contribute(List<Commit> commits);
}
