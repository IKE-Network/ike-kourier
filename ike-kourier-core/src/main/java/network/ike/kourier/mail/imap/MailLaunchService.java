package network.ike.kourier.mail.imap;

import network.ike.kourier.Commit;
import network.ike.kourier.CommitBuilder;
import network.ike.kourier.Ids;
import network.ike.kourier.KourierException;
import network.ike.kourier.KourierFile;
import network.ike.kourier.KourierPattern;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.KourierView;
import network.ike.kourier.MailKourier;
import network.ike.kourier.ServiceKey;
import network.ike.kourier.api.CapabilityRegistry;
import network.ike.kourier.api.KourierStation;
import network.ike.kourier.api.MailAdapter;
import network.ike.kourier.api.MailAdapter.MailFact;
import network.ike.kourier.api.MailAdapter.MailLocation;
import network.ike.kourier.api.Service;

import java.io.IOException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The mail adapter service: launches one mail triage kourier for each new message a
 * {@link MailAdapter} reports, and records a message found at a new place in the store.
 *
 * <p><b>A kourier is launched once.</b> A kourier's UUID follows from the message identifier,
 * so before it launches, the service asks the station whether it already holds that kourier. It
 * launches only when the station does not. This matters because each launch draws a fresh random
 * content key: a second launch commit would have the same STAMP and different content, and a
 * station keeps the first and refuses the second.
 *
 * <p><b>A moved message gets a new location version and no new kourier.</b> When a message
 * whose kourier the station holds is reported at a location other than the latest Mail store
 * location the kourier records, the service writes one commit with a new version of that
 * semantic. The commit's prior commits are the kourier's heads and its time is one millisecond
 * after the latest of them, as {@link Service} asks. When a scan reports several copies of one
 * message and any copy is where the kourier says the message is, nothing is written, so two
 * copies do not make the location flip with every scan. Otherwise the first copy in the scan's
 * order is recorded.
 *
 * <p>The service changes nothing in the mail store, holds no credential, and keeps nothing
 * between scans except the latest report of each message, which a new scan rebuilds.
 */
public final class MailLaunchService implements Service {

    /**
     * What one scan did.
     *
     * @param launched  the kouriers launched, in the scan's order
     * @param relocated the kouriers that got a new Mail store location version
     * @param unchanged the kouriers the station already held at the reported location
     */
    public record ScanOutcome(List<UUID> launched, List<UUID> relocated, List<UUID> unchanged) {
    }

    private final MailAdapter adapter;
    private final CapabilityRegistry registry;
    private final ServiceKey key;
    private final UUID policy;
    private final long hopBudget;
    private final KourierStation station;
    private final SecureRandom random;
    private final Map<UUID, List<MailFact>> lastSeen = new ConcurrentHashMap<>();

    /**
     * Makes the service with a new secure random source for content keys.
     *
     * @param adapter   the adapter that reads the mail store
     * @param registry  the registry that names the services granted each message's content
     * @param key       the mail adapter service's key, with its private half
     * @param policy    the UUID of the turn policy's rule source, written to each envelope
     * @param hopBudget the number of further commits each kourier may receive
     * @param station      the station the kouriers are kept on
     */
    public MailLaunchService(MailAdapter adapter, CapabilityRegistry registry, ServiceKey key, UUID policy,
                             long hopBudget, KourierStation station) {
        this(adapter, registry, key, policy, hopBudget, station, new SecureRandom());
    }

    /**
     * Makes the service with a given random source.
     *
     * @param adapter   the adapter that reads the mail store
     * @param registry  the registry that names the services granted each message's content
     * @param key       the mail adapter service's key, with its private half
     * @param policy    the UUID of the turn policy's rule source, written to each envelope
     * @param hopBudget the number of further commits each kourier may receive
     * @param station      the station the kouriers are kept on
     * @param random    the random source for content keys, nonces and one-time keys
     */
    public MailLaunchService(MailAdapter adapter, CapabilityRegistry registry, ServiceKey key, UUID policy,
                             long hopBudget, KourierStation station, SecureRandom random) {
        this.adapter = Objects.requireNonNull(adapter, "adapter");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.key = Objects.requireNonNull(key, "key");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.hopBudget = hopBudget;
        this.station = Objects.requireNonNull(station, "station");
        this.random = Objects.requireNonNull(random, "random");
    }

    /**
     * The service's identity.
     *
     * @return the mail adapter service's concept UUID, the STAMP author of its commits
     */
    @Override
    public UUID service() {
        return key.service();
    }

    /**
     * Scans the mail store and brings the station up to date: launches a kourier for each message
     * the station holds no kourier for, and writes a new Mail store location version for each
     * message the station holds at another location. Each commit is delivered to the station before
     * the next message is looked at.
     *
     * @param since the earliest received time to scan from
     * @return what the scan did
     * @throws IOException      if the mail store cannot be read
     * @throws KourierException if the station refuses a commit
     */
    public synchronized ScanOutcome scan(Instant since) throws IOException {
        Map<UUID, List<MailFact>> byKourier = new LinkedHashMap<>();
        for (MailFact fact : adapter.scan(since)) {
            byKourier.computeIfAbsent(MailKourier.kourierId(fact.messageIdentifier()), id -> new ArrayList<>())
                    .add(fact);
        }
        List<UUID> launched = new ArrayList<>();
        List<UUID> relocated = new ArrayList<>();
        List<UUID> unchanged = new ArrayList<>();
        for (Map.Entry<UUID, List<MailFact>> entry : byKourier.entrySet()) {
            UUID kourier = entry.getKey();
            List<MailFact> copies = List.copyOf(entry.getValue());
            lastSeen.put(kourier, copies);
            boolean isNew = station.commits(kourier).isEmpty() && launch(copies.getFirst());
            if (isNew) {
                launched.add(kourier);
            }
            List<Commit> held = station.commits(kourier).orElseThrow();
            Optional<Commit> moved = relocation(held, copies);
            if (moved.isPresent()) {
                // Rule D1: a delivery is the whole kourier file, so the station can verify it.
                station.accept(KourierFile.bytes(KourierFile.merge(held, List.of(moved.get()))));
                relocated.add(kourier);
            } else if (!isNew) {
                unchanged.add(kourier);
            }
        }
        return new ScanOutcome(List.copyOf(launched), List.copyOf(relocated), List.copyOf(unchanged));
    }

    /**
     * Contributes the service's commit on a kourier it is shown: a new Mail store location
     * version when the latest scan found the kourier's message somewhere other than where
     * these commits say it is. The service never launches here, because a launch has no prior
     * commits to be shown.
     *
     * @param commits the kourier's commits, in canonical order
     * @return the signed location commit, or empty when the commits already record where the
     *         latest scan found the message, or the latest scan did not report the message
     */
    @Override
    public Optional<Commit> contribute(List<Commit> commits) {
        if (commits.isEmpty()) {
            return Optional.empty();
        }
        List<MailFact> copies = lastSeen.get(commits.getFirst().kourier());
        return copies == null ? Optional.empty() : relocation(commits, copies);
    }

    /**
     * Launches the kourier for a message and delivers it to the station.
     *
     * @return true when this call launched it, false when the station turned out to hold it already
     */
    private boolean launch(MailFact fact) {
        Commit launch = MailKourier.launch(fact, policy, hopBudget, key,
                registry.readersFor(KourierTerm.MAIL_TRIAGE.id()), random);
        try {
            station.accept(KourierFile.bytes(List.of(launch)));
            return true;
        } catch (KourierException e) {
            if (station.commits(launch.kourier()).isPresent()) {
                // Another launcher delivered this kourier first. The station keeps that launch.
                return false;
            }
            throw e;
        }
    }

    /** The commit that records a message's new location, or empty when it has not moved. */
    private Optional<Commit> relocation(List<Commit> commits, List<MailFact> copies) {
        UUID kourier = commits.getFirst().kourier();
        UUID semantic = MailKourier.singleton(kourier, "mail-store-location");
        List<KourierView.Entry> versions = KourierView.of(commits).history(semantic);
        if (versions.isEmpty()) {
            return Optional.empty();
        }
        MailLocation recorded = location(versions.getLast());
        for (MailFact copy : copies) {
            if (copy.location().equals(recorded)) {
                return Optional.empty();
            }
        }
        MailLocation now = copies.getFirst().location();
        List<Commit> heads = KourierFile.heads(commits);
        long latest = 0;
        for (Commit head : heads) {
            latest = Math.max(latest, head.time());
        }
        return Optional.of(new CommitBuilder(kourier, key.service(), KourierTerm.KOURIER_MODULE.id(),
                latest + 1, heads)
                .semantic(semantic, KourierPattern.MAIL_STORE_LOCATION, versions.getLast().referencedComponent(),
                        now.account(), now.storeKind(), now.folder(), now.folderValidity(),
                        now.messageNumber(), now.immutableIdentifier())
                .seal(key));
    }

    private static MailLocation location(KourierView.Entry entry) {
        KourierPattern p = KourierPattern.MAIL_STORE_LOCATION;
        return new MailLocation(
                entry.field(p, "Mail account").getStringValue(),
                Ids.uuid(entry.field(p, "Mail store kind").getPublicId()),
                entry.field(p, "Mail folder").getStringValue(),
                entry.field(p, "Folder validity").getLong().getValue(),
                entry.field(p, "Message number in folder").getLong().getValue(),
                entry.field(p, "Immutable store identifier").getStringValue());
    }
}
