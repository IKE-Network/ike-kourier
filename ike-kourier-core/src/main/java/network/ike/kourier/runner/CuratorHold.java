package network.ike.kourier.runner;

import network.ike.kourier.Commit;
import network.ike.kourier.Ids;
import network.ike.kourier.KourierFile;
import network.ike.kourier.KourierPattern;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.KourierView;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * A kourier that waits for the curator stays with the curator it reached (KEC, 2026-12-10). A
 * kourier waits for the curator when it has one head and that head is a kernel's round close
 * that routes to the curator. While it waits, no service but that curator adds to it, and it is
 * delivered to no station but that curator's. Once the curator has written, the kourier no longer
 * waits, and every service of its topic may take part again.
 *
 * <p>The curator it reached is the curator on the station of the kernel that wrote the round
 * close: the curator service whose delivery folder is the kernel's. When that station has no
 * curator it is the fleet's first curator. Every station works this out alike, from the same
 * fleet configuration, so they all name the same curator.
 */
public final class CuratorHold {

    private CuratorHold() {
    }

    /**
     * The round close a kourier waits on: its only head, when that head routes to the curator.
     *
     * @param commits the kourier's commits, in any order
     * @return the head, empty when the kourier is not waiting for the curator
     */
    public static Optional<Commit> waitingOn(Collection<Commit> commits) {
        if (commits.isEmpty()) {
            return Optional.empty();
        }
        List<Commit> heads = KourierFile.heads(commits);
        if (heads.size() != 1) {
            return Optional.empty();
        }
        Commit head = heads.getFirst();
        for (KourierView.Entry close : KourierView.of(KourierFile.order(commits)).latest(KourierPattern.ROUND_CLOSE)) {
            if (close.commit().equals(head.id())) {
                UUID decision = Ids.uuid(close.field(KourierPattern.ROUND_CLOSE, "Routing decision").getPublicId());
                return KourierTerm.SURFACE_TO_CURATOR.id().equals(decision) ? Optional.of(head) : Optional.empty();
            }
        }
        return Optional.empty();
    }

    /**
     * The curator a waiting kourier stays with.
     *
     * @param commits   the kourier's commits, in any order
     * @param curators  the fleet's curator services, in the fleet's order
     * @param locators  the delivery folder of each service the fleet declares
     * @return the curator, empty when the kourier is not waiting or the fleet has no curator
     */
    public static Optional<UUID> reached(Collection<Commit> commits, Set<UUID> curators, Map<UUID, String> locators) {
        Objects.requireNonNull(curators, "curators");
        Objects.requireNonNull(locators, "locators");
        Optional<Commit> close = waitingOn(commits);
        if (close.isEmpty() || curators.isEmpty()) {
            return Optional.empty();
        }
        String kernelFolder = locators.get(close.get().author());
        if (kernelFolder != null) {
            for (UUID curator : curators) {
                if (kernelFolder.equals(locators.get(curator))) {
                    return Optional.of(curator);
                }
            }
        }
        return Optional.of(curators.iterator().next());
    }
}
