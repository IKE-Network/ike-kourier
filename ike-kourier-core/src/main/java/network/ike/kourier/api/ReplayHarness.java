package network.ike.kourier.api;

import network.ike.kourier.Commit;

import java.util.List;

/**
 * Runs a recorded kourier again and compares. Workstream: replay harness.
 *
 * <p>Replay starts from the launch commit, shows each service the commits it was shown before,
 * and checks that the service returns a commit with the same content hash. A difference is a
 * service that is not a pure function of what it read.
 */
public interface ReplayHarness {

    /**
     * One commit that came out differently on replay.
     *
     * @param recorded the commit in the recorded kourier
     * @param replayed the commit the service returned on replay, or {@code null} when it
     *                 returned none
     */
    record Difference(Commit recorded, Commit replayed) {
    }

    /**
     * Replays a recorded kourier against services.
     *
     * @param recorded the recorded kourier's commits, in canonical order
     * @param services the services to run, each matched to the recorded commits it authored
     * @return the differences, empty when the replay matches
     */
    List<Difference> replay(List<Commit> recorded, List<Service> services);
}
