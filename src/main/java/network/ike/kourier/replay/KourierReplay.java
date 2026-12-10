package network.ike.kourier.replay;

import network.ike.kourier.Commit;
import network.ike.kourier.KourierException;
import network.ike.kourier.KourierFile;
import network.ike.kourier.api.ReplayHarness;
import network.ike.kourier.api.Station;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Replays a recorded kourier against stations, one recorded commit at a time.
 *
 * <p>The launch commit is taken as recorded, because its content key, nonce and one-time keys are
 * random and no station could write it twice. Every later commit is asked of its authoring
 * station again. The station is shown the commits the recorded commit names as prior commits,
 * with their ancestors, and nothing else: not a commit written beside it in the same round, and
 * not a later one. What it returns is compared with the recorded commit by content hash, so a
 * replay needs no station's signing private key to judge equality.
 *
 * <p>Each station is always shown recorded commits, never replayed ones. A commit that comes out
 * differently is reported and the replay goes on along the recorded chain, so one difference does
 * not hide a later one and does not cause one either.
 *
 * <p>The harness keeps no state and calls no effector.
 */
public final class KourierReplay implements ReplayHarness {

    /**
     * Creates a replay harness.
     */
    public KourierReplay() {
    }

    /**
     * Replays a recorded kourier against stations.
     *
     * <p>The recorded commits are put in canonical order first. A commit without prior commits,
     * the launch commit, is not replayed. A commit whose authoring station is not among the
     * stations is not replayed either and is not reported: {@link #unreplayed} names those
     * commits. A station that returns no commit is reported as a difference whose replayed
     * commit is {@code null}.
     *
     * @param recorded the recorded kourier's commits
     * @param stations the stations to run, each matched by {@link Station#station()} to the
     *                 recorded commits it authored
     * @return the differences in canonical order of their recorded commits, empty when the
     *         replay matches
     * @throws KourierException if a prior commit is missing from the recorded commits, or two
     *                          stations have the same identity
     */
    @Override
    public List<Difference> replay(List<Commit> recorded, List<Station> stations) {
        Map<UUID, Station> byIdentity = byIdentity(stations);
        List<Commit> ordered = KourierFile.order(recorded);
        List<Difference> differences = new ArrayList<>();
        for (Commit commit : ordered) {
            Station station = byIdentity.get(commit.author());
            if (commit.priors().isEmpty() || station == null) {
                continue;
            }
            Optional<Commit> replayed = station.contribute(shown(ordered, commit));
            if (replayed.isEmpty()) {
                differences.add(new Difference(commit, null));
            } else if (!Arrays.equals(commit.contentHash(), replayed.get().contentHash())) {
                differences.add(new Difference(commit, replayed.get()));
            }
        }
        return differences;
    }

    /**
     * The recorded commits a replay with these stations does not run: every commit after the
     * launch commit whose authoring station is not among the stations. A replay that reports no
     * difference has checked the whole kourier only when this is empty.
     *
     * @param recorded the recorded kourier's commits
     * @param stations the stations a replay would run
     * @return the commits no station would be asked for, in canonical order
     * @throws KourierException if a prior commit is missing from the recorded commits, or two
     *                          stations have the same identity
     */
    public List<Commit> unreplayed(List<Commit> recorded, List<Station> stations) {
        Map<UUID, Station> byIdentity = byIdentity(stations);
        List<Commit> result = new ArrayList<>();
        for (Commit commit : KourierFile.order(recorded)) {
            if (!commit.priors().isEmpty() && !byIdentity.containsKey(commit.author())) {
                result.add(commit);
            }
        }
        return result;
    }

    /**
     * The commits a station is shown when one recorded commit is replayed: the commits that
     * commit names as prior commits, and their ancestors back to the launch commit.
     *
     * @param recorded the recorded kourier's commits
     * @param commit   the recorded commit being replayed
     * @return the prior commits and their ancestors, in canonical order
     * @throws KourierException if a prior commit or an ancestor is missing from the recorded
     *                          commits
     */
    public static List<Commit> shown(Collection<Commit> recorded, Commit commit) {
        Map<UUID, Commit> byId = new LinkedHashMap<>();
        for (Commit each : recorded) {
            byId.putIfAbsent(each.id(), each);
        }
        Set<UUID> reached = new HashSet<>();
        List<Commit> ancestors = new ArrayList<>();
        Deque<UUID> toVisit = new ArrayDeque<>(commit.priors());
        while (!toVisit.isEmpty()) {
            UUID id = toVisit.pop();
            if (!reached.add(id)) {
                continue;
            }
            Commit ancestor = byId.get(id);
            if (ancestor == null) {
                throw new KourierException("Commit " + id + ", an ancestor of commit " + commit.id()
                        + ", is missing from the recorded kourier.");
            }
            ancestors.add(ancestor);
            toVisit.addAll(ancestor.priors());
        }
        return KourierFile.order(ancestors);
    }

    private static Map<UUID, Station> byIdentity(List<Station> stations) {
        Map<UUID, Station> byIdentity = new LinkedHashMap<>();
        for (Station station : stations) {
            if (byIdentity.putIfAbsent(station.station(), station) != null) {
                throw new KourierException("Two stations to replay have the identity " + station.station()
                        + ".");
            }
        }
        return byIdentity;
    }
}
