package network.ike.kourier.runner;

import network.ike.kourier.Commit;
import network.ike.kourier.Ids;
import network.ike.kourier.KourierFile;
import network.ike.kourier.KourierPattern;
import network.ike.kourier.KourierView;
import network.ike.kourier.api.CapabilityRegistry;
import network.ike.kourier.api.Failsafe;
import network.ike.kourier.api.KourierStation;
import network.ike.kourier.api.KourierStation.Receipt;
import network.ike.kourier.api.KourierTransport;
import network.ike.kourier.api.Service;
import network.ike.kourier.station.file.FileKourierStation;
import network.ike.kourier.runner.PassReport.Contribution;
import network.ike.kourier.runner.PassReport.Delivery;
import network.ike.kourier.runner.PassReport.Failure;
import network.ike.kourier.runner.PassReport.Stage;
import network.ike.kourier.runner.PassReport.TakenIn;
import network.ike.kourier.transport.FailsafeSender;
import network.ike.kourier.transport.ResendFailsafe;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Runs the services of one station on the station's kouriers, and delivers what they write.
 *
 * <p>The runner holds one {@link KourierStation}, the services that run on it, each with a
 * {@link Phase}, a {@link CapabilityRegistry}, and a way to reach the delivery locators of
 * services on other stations. It holds no key: each service signs its own commits. It has no
 * thread and no clock: the caller calls {@link #runOnce} or {@link #runUntilQuiet} with the
 * time, and decides when.
 *
 * <h2>One pass</h2>
 *
 * <ol>
 * <li><b>Take in.</b> The station's waiting deliveries are accepted, and then each launcher runs.
 * A launcher that throws is reported and the pass goes on.</li>
 * <li><b>Contribute.</b> For each kourier, one snapshot of its commits is taken and that same
 * snapshot is shown to every {@link Phase#CONTRIBUTE} service, so the services of this station are
 * blind to each other within a pass. Then their commits are accepted into the station.</li>
 * <li><b>Close.</b> The {@link Phase#CLOSE} services are shown a kourier only when it is quiet:
 * no contributing service of this station wrote a commit on it in this pass, and the station has
 * accepted no commit into it for the quiet period. The quiet period is how a kernel waits for
 * the bundles of services on other stations before it closes a round.</li>
 * <li><b>Effect.</b> The {@link Phase#EFFECT} services are shown a new snapshot of each kourier
 * that no closing service changed in this pass. A kourier that was closed in this pass is shown
 * to them in the next pass.</li>
 * <li><b>Deliver.</b> Each kourier that gained a commit written on this station in this pass, by a
 * service or a launcher, is sent whole (rule D1) to the services on other stations that handle its
 * request topics. A kourier that changed only because a delivery arrived is not sent on: its
 * sender has already sent it to every service. Then the failsafe is told what each changed
 * kourier now holds, and what is due is sent again.</li>
 * </ol>
 *
 * <p>A service that throws is reported with its service, the kourier and the exception's
 * message, and the pass goes on with the other services and kouriers. A commit the station refuses
 * is reported and not thrown.
 *
 * <h2>The quiet period and a restart</h2>
 *
 * <p>The runner keeps in memory, for each kourier, the time of the pass in which the station last
 * accepted a commit into it. It learns of a change from the station's change notices, so a commit
 * accepted between two passes counts as accepted at the later pass. After a restart nothing is
 * remembered, and every kourier the station holds counts as last changed at the time of the first
 * pass. A kernel therefore waits one whole quiet period after a restart before it closes a
 * round, and never closes one early.
 *
 * <h2>Where a kourier is delivered</h2>
 *
 * <p>The topics are those of the kourier's requests, outstanding or satisfied. For each topic
 * the registry names the services that handle it. The services of this station are the phase
 * services and the services named with the launchers. A locator is sent to once in a pass, and
 * a locator that a service of this station also declares is left out, because it is this station's
 * own delivery folder.
 *
 * <h2>The failsafe</h2>
 *
 * <p>A file is sent through a {@link FailsafeSender} for the service of this station that wrote
 * its last head, so that the head is watched and the bytes are kept (rule D7). Each service has
 * its own sender and {@link ResendFailsafe}, which the runner drives with the time of the pass.
 * When a kourier changes, every sender is shown its commits, which stops the wait for a head
 * that another service has answered and for a kourier at rest. At the end of a pass every
 * sender sends again what is due, byte for byte. The schedule is the failsafe's own.
 *
 * <p>A first delivery that fails is reported. The failsafe sender records it all the same, so
 * it is sent again on the failsafe's schedule, with the bytes of the first try, like a delivery
 * that was made and never answered.
 *
 * <p>What the senders remember is lost at a restart, so the first pass of a runner makes it
 * again from the station: every kourier that has an outstanding request and a head written by a
 * service of this station is delivered once more, as a first delivery, and its wait starts again
 * from five minutes. A receiver that already holds the file takes it in as a duplicate.
 *
 * <h2>What the runner leaves alone</h2>
 *
 * <p>It never reorders, drops or rewrites a commit: it hands a service's commit to the station
 * with the snapshot the service was shown. It calls nothing that needs a content grant. Of a
 * kourier it reads only the commits' authors and prior commits and the Request topic field of
 * its requests. It does not read the hop budget: the kernel and the effector stop at it, and
 * the station reports a kourier that has reached it as set aside.
 *
 * <p>One pass runs at a time. A runner is made for one station object, and registers one change
 * listener on it.
 */
public final class StationRunner {

    /** A kourier and a locator it is delivered to. */
    private record Target(UUID kourier, String locator) {
    }

    /** A service of this station with its phase. */
    private record Local(Phase phase, UUID id, Service service) {
    }

    /** A launcher with the service that signs its commits. */
    private record Launching(UUID service, Launcher launcher) {
    }

    /** The clock the failsafe senders read: the time of the pass that is running. */
    private static final class PassClock extends Clock {
        private volatile Instant now = Instant.EPOCH;

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    /**
     * Collects the parts of a runner.
     */
    public static final class Builder {
        private final KourierStation station;
        private final CapabilityRegistry registry;
        private final List<Local> services = new ArrayList<>();
        private final List<Launching> launchers = new ArrayList<>();
        private Intake intake;
        private Function<String, KourierTransport> transports = locator -> null;
        private Set<UUID> curators = Set.of();
        private Duration quietPeriod = Duration.ZERO;

        private Builder(KourierStation station, CapabilityRegistry registry) {
            this.station = Objects.requireNonNull(station, "station");
            this.registry = Objects.requireNonNull(registry, "registry");
            if (station instanceof FileKourierStation fileStation) {
                this.intake = () -> {
                    List<TakenIn> taken = new ArrayList<>();
                    for (FileKourierStation.Delivered delivered : fileStation.acceptDelivered()) {
                        taken.add(new TakenIn(delivered.fileName(), delivered.receipt(), delivered.refusal()));
                    }
                    return taken;
                };
            }
        }

        /**
         * Adds a service that runs on this station.
         *
         * @param phase   when in a pass the service is shown a kourier
         * @param service the service
         * @return this builder
         */
        public Builder service(Phase phase, Service service) {
            Objects.requireNonNull(phase, "phase");
            services.add(new Local(phase, Objects.requireNonNull(service, "service").service(), service));
            return this;
        }

        /**
         * Adds a launcher that runs at the start of each pass.
         *
         * @param service  the service that signs the launcher's commits, which counts as a
         *                 service of this station
         * @param launcher the launcher
         * @return this builder
         */
        public Builder launcher(UUID service, Launcher launcher) {
            launchers.add(new Launching(Objects.requireNonNull(service, "service"),
                    Objects.requireNonNull(launcher, "launcher")));
            return this;
        }

        /**
         * Sets how the station takes in waiting deliveries. A {@link FileKourierStation} needs no
         * call: its {@link FileKourierStation#acceptDelivered()} is used.
         *
         * @param intake the intake
         * @return this builder
         */
        public Builder intake(Intake intake) {
            this.intake = Objects.requireNonNull(intake, "intake");
            return this;
        }

        /**
         * Sets one transport for every delivery locator.
         *
         * @param transport the transport
         * @return this builder
         */
        public Builder transport(KourierTransport transport) {
            Objects.requireNonNull(transport, "transport");
            this.transports = locator -> transport;
            return this;
        }

        /**
         * Sets how a transport is chosen for a delivery locator.
         *
         * @param transports the transport for a locator, or null when the locator cannot be
         *                   reached, which is reported as a failed delivery
         * @return this builder
         */
        public Builder transports(Function<String, KourierTransport> transports) {
            this.transports = Objects.requireNonNull(transports, "transports");
            return this;
        }

        /**
         * Sets how long a kourier is left unchanged before the closing services are shown it.
         * The default is zero.
         *
         * @param quietPeriod the quiet period, zero or longer
         * @return this builder
         */
        public Builder quietPeriod(Duration quietPeriod) {
            if (Objects.requireNonNull(quietPeriod, "quietPeriod").isNegative()) {
                throw new IllegalArgumentException("The quiet period is zero or longer.");
            }
            this.quietPeriod = quietPeriod;
            return this;
        }

        /**
         * Names the fleet's curator services, in the fleet's order. A kourier that waits for the
         * curator stays with the curator it reached ({@link CuratorHold}): no other service adds
         * to it and it is delivered only to that curator's station. A runner that names no
         * curators holds nothing: every service is shown every kourier, as before.
         *
         * @param curators the curator services
         * @return this builder
         */
        public Builder curators(Collection<UUID> curators) {
            this.curators = new LinkedHashSet<>(Objects.requireNonNull(curators, "curators"));
            return this;
        }

        /**
         * Makes the runner and registers its change listener on the station.
         *
         * @return the runner
         */
        public StationRunner build() {
            return new StationRunner(this);
        }
    }

    private final KourierStation station;
    private final CapabilityRegistry registry;
    private final List<Local> services;
    private final List<Launching> launchers;
    private final Set<UUID> localServices = new HashSet<>();
    private final Set<UUID> curators;
    private final Intake intake;
    private final Duration quietPeriod;
    private final PassClock clock = new PassClock();
    private final KourierTransport routing;
    private final Map<UUID, FailsafeSender> senders = new LinkedHashMap<>();
    private final Map<UUID, Instant> lastChanged = new HashMap<>();
    private final Set<UUID> noticed = ConcurrentHashMap.newKeySet();
    private boolean recovered;

    private StationRunner(Builder builder) {
        this.station = builder.station;
        this.registry = builder.registry;
        this.services = List.copyOf(builder.services);
        this.launchers = List.copyOf(builder.launchers);
        this.intake = builder.intake;
        this.quietPeriod = builder.quietPeriod;
        this.curators = Collections.unmodifiableSet(new LinkedHashSet<>(builder.curators));
        for (Local local : services) {
            localServices.add(local.id());
        }
        for (Launching launching : launchers) {
            localServices.add(launching.service());
        }
        Function<String, KourierTransport> transports = builder.transports;
        this.routing = (locator, kourier, headHash, kourierFile) -> {
            KourierTransport transport = transports.apply(locator);
            if (transport == null) {
                throw new IOException("No transport reaches the delivery locator " + locator + ".");
            }
            transport.deliver(locator, kourier, headHash, kourierFile);
        };
        station.onChange(noticed::add);
    }

    /**
     * Starts a runner for a station.
     *
     * @param station     the station whose kouriers the services are shown
     * @param registry the registry that names the services that handle a topic and where they
     *                 are reached
     * @return a builder to add the services to
     */
    public static Builder on(KourierStation station, CapabilityRegistry registry) {
        return new Builder(station, registry);
    }

    /**
     * The quiet period.
     *
     * @return how long a kourier is left unchanged before the closing services are shown it
     */
    public Duration quietPeriod() {
        return quietPeriod;
    }

    /**
     * Makes one pass: take in, contribute, close, effect, deliver. The class description gives
     * the rules.
     *
     * @param now the time of the pass, which the quiet period and the failsafe are measured with
     * @return what the pass did
     */
    public synchronized PassReport runOnce(Instant now) {
        Objects.requireNonNull(now, "now");
        clock.now = now;
        List<TakenIn> takenIn = new ArrayList<>();
        List<Contribution> contributions = new ArrayList<>();
        List<UUID> heldForQuiet = new ArrayList<>();
        List<Delivery> deliveries = new ArrayList<>();
        List<Delivery> resends = new ArrayList<>();
        List<Failure> failures = new ArrayList<>();

        // Take in. The change notices tell which kouriers a delivery or a launcher changed.
        if (intake != null) {
            try {
                takenIn.addAll(intake.take());
            } catch (RuntimeException e) {
                failures.add(new Failure(Stage.INTAKE, Optional.empty(), Optional.empty(), message(e)));
            }
        }
        Set<UUID> changed = new LinkedHashSet<>(drainNoticed());
        for (Launching launching : launchers) {
            try {
                launching.launcher().launch(now);
            } catch (Exception e) {
                failures.add(new Failure(Stage.LAUNCH, Optional.of(launching.service()), Optional.empty(),
                        message(e)));
            }
        }
        Set<UUID> launched = new LinkedHashSet<>(drainNoticed());
        changed.addAll(launched);
        Set<UUID> gained = new LinkedHashSet<>(launched);
        for (UUID kourier : changed) {
            lastChanged.put(kourier, now);
        }
        List<UUID> kouriers = station.kouriers();
        for (UUID kourier : kouriers) {
            lastChanged.putIfAbsent(kourier, now);
        }

        // Contribute: one snapshot for every contributing service.
        Set<UUID> contributed = new HashSet<>();
        for (UUID kourier : kouriers) {
            if (show(Phase.CONTRIBUTE, kourier, now, contributions, failures)) {
                contributed.add(kourier);
            }
        }

        // Close: only a quiet kourier.
        Set<UUID> closed = new HashSet<>();
        for (UUID kourier : kouriers) {
            if (contributed.contains(kourier)) {
                continue;
            }
            if (Duration.between(lastChanged.get(kourier), now).compareTo(quietPeriod) < 0) {
                if (has(Phase.CLOSE)) {
                    heldForQuiet.add(kourier);
                }
                continue;
            }
            if (show(Phase.CLOSE, kourier, now, contributions, failures)) {
                closed.add(kourier);
            }
        }

        // Effect: a new snapshot, and not in the pass that closed the kourier.
        Set<UUID> effected = new HashSet<>();
        for (UUID kourier : kouriers) {
            if (!closed.contains(kourier) && show(Phase.EFFECT, kourier, now, contributions, failures)) {
                effected.add(kourier);
            }
        }

        gained.addAll(contributed);
        gained.addAll(closed);
        gained.addAll(effected);
        if (!recovered) {
            recovered = true;
            gained.addAll(unanswered());
        }
        changed.addAll(gained);
        for (UUID kourier : drainNoticed()) {
            // A commit accepted from outside the runner while the pass ran.
            changed.add(kourier);
            lastChanged.put(kourier, now);
        }

        deliver(now, gained, changed, deliveries, resends, failures);
        return new PassReport(now, takenIn, new ArrayList<>(launched), contributions, heldForQuiet, deliveries,
                resends, failures);
    }

    /**
     * Makes passes at one time until a pass is quiet, as {@link PassReport#quiet()} says, or
     * the most passes allowed have been made. The hop budget bounds each kourier, and
     * {@code maxPasses} bounds the runner.
     *
     * @param now       the time of every pass
     * @param maxPasses the most passes to make, at least one
     * @return the report of each pass, and whether the last one was quiet
     */
    public synchronized RunReport runUntilQuiet(Instant now, int maxPasses) {
        if (maxPasses < 1) {
            throw new IllegalArgumentException("A run makes at least one pass.");
        }
        List<PassReport> passes = new ArrayList<>();
        for (int pass = 0; pass < maxPasses; pass++) {
            PassReport report = runOnce(now);
            passes.add(report);
            if (report.quiet()) {
                return new RunReport(passes, true);
            }
        }
        return new RunReport(passes, false);
    }

    private boolean has(Phase phase) {
        for (Local local : services) {
            if (local.phase() == phase) {
                return true;
            }
        }
        return false;
    }

    /**
     * Shows one snapshot of a kourier to every service of a phase, then hands their commits to
     * the station.
     *
     * @return true when the station accepted a commit
     */
    private boolean show(Phase phase, UUID kourier, Instant now, List<Contribution> contributions,
                         List<Failure> failures) {
        if (!has(phase)) {
            return false;
        }
        Optional<List<Commit>> held = station.commits(kourier);
        if (held.isEmpty()) {
            return false;
        }
        List<Commit> snapshot = held.get();
        // A kourier that waits for the curator is shown to that curator alone.
        boolean waiting = !curators.isEmpty() && CuratorHold.waitingOn(snapshot).isPresent();
        Optional<UUID> reached = waiting ? CuratorHold.reached(snapshot, curators, locators(snapshot)) : Optional.empty();
        Map<Local, Commit> written = new LinkedHashMap<>();
        for (Local local : services) {
            if (local.phase() != phase) {
                continue;
            }
            if (waiting && !reached.map(local.id()::equals).orElse(false)) {
                continue;
            }
            try {
                Optional<Commit> commit = local.service().contribute(snapshot);
                if (commit != null && commit.isPresent()) {
                    written.put(local, commit.get());
                }
            } catch (RuntimeException e) {
                failures.add(new Failure(Stage.SERVICE, Optional.of(local.id()), Optional.of(kourier), message(e)));
            }
        }
        boolean accepted = false;
        for (Map.Entry<Local, Commit> entry : written.entrySet()) {
            Commit commit = entry.getValue();
            try {
                // Rule D1: the station is handed a whole file, the snapshot with the one commit.
                Receipt receipt = station.accept(KourierFile.bytes(KourierFile.merge(snapshot, List.of(commit))));
                if (receipt == Receipt.ACCEPTED) {
                    accepted = true;
                    lastChanged.put(kourier, now);
                    contributions.add(new Contribution(phase, entry.getKey().id(), kourier, commit.id()));
                }
            } catch (RuntimeException e) {
                failures.add(new Failure(Stage.ACCEPT, Optional.of(entry.getKey().id()), Optional.of(kourier),
                        message(e)));
            }
        }
        return accepted;
    }

    private void deliver(Instant now, Set<UUID> gained, Set<UUID> changed, List<Delivery> deliveries,
                         List<Delivery> resends, List<Failure> failures) {
        Set<Target> targets = new LinkedHashSet<>();
        for (UUID kourier : gained) {
            Optional<List<Commit>> held = station.commits(kourier);
            if (held.isPresent()) {
                for (String locator : remoteLocators(held.get())) {
                    targets.add(new Target(kourier, locator));
                }
            }
        }
        for (Target target : targets) {
            Optional<List<Commit>> held = station.commits(target.kourier());
            if (held.isEmpty()) {
                continue;
            }
            List<Commit> commits = held.get();
            try {
                deliveries.add(new Delivery(target.kourier(), target.locator(), send(target.locator(), commits), 1));
            } catch (IOException | RuntimeException e) {
                failures.add(new Failure(Stage.DELIVERY, Optional.empty(), Optional.of(target.kourier()),
                        target.locator() + ": " + message(e)));
            }
            changed.add(target.kourier());
        }

        // The failsafe's observed path, then what is due.
        for (UUID kourier : changed) {
            Optional<List<Commit>> held = station.commits(kourier);
            if (held.isPresent()) {
                for (FailsafeSender sender : senders.values()) {
                    sender.observed(held.get());
                }
            }
        }
        for (FailsafeSender sender : senders.values()) {
            try {
                for (Failsafe.Resend resend : sender.resendDue()) {
                    resends.add(new Delivery(resend.kourier(), resend.locator(), resend.head(), resend.attempt()));
                }
            } catch (IOException | RuntimeException e) {
                failures.add(new Failure(Stage.RESEND, Optional.empty(), Optional.empty(), message(e)));
            }
        }
    }

    /**
     * The kouriers that wait for an answer from another station: those with an outstanding request
     * and a head written by a service of this station.
     */
    private List<UUID> unanswered() {
        List<UUID> result = new ArrayList<>();
        for (UUID kourier : station.kouriers()) {
            Optional<List<Commit>> held = station.commits(kourier);
            if (held.isEmpty() || KourierView.of(held.get()).outstandingRequests().isEmpty()) {
                continue;
            }
            for (Commit head : KourierFile.heads(held.get())) {
                if (localServices.contains(head.author())) {
                    result.add(kourier);
                    break;
                }
            }
        }
        return result;
    }

    /**
     * Sends a whole kourier file to a locator, through the failsafe sender of the service of
     * this station that wrote its last head, or straight through the transport when no head is by
     * a service of this station.
     *
     * @return the STAMP UUID of the head the delivery is reported with
     */
    private UUID send(String locator, List<Commit> commits) throws IOException {
        List<Commit> heads = KourierFile.heads(commits);
        Commit own = null;
        for (Commit head : heads) {
            if (localServices.contains(head.author())) {
                own = head;
            }
        }
        if (own == null) {
            routing.deliver(locator, heads.getLast().kourier(), heads.getLast().hash(), KourierFile.bytes(commits));
            return heads.getLast().id();
        }
        UUID author = own.author();
        FailsafeSender sender = senders.computeIfAbsent(author,
                service -> new FailsafeSender(service, routing, new ResendFailsafe(), clock));
        sender.send(locator, commits);
        return own.id();
    }

    /**
     * The delivery locators of the services on other stations that handle the topics of a
     * kourier's requests, without the locators a service of this station declares.
     */
    private List<String> remoteLocators(List<Commit> commits) {
        if (!curators.isEmpty() && CuratorHold.waitingOn(commits).isPresent()) {
            // A kourier that waits for the curator goes to that curator's station alone.
            Map<UUID, String> locators = locators(commits);
            Optional<UUID> reached = CuratorHold.reached(commits, curators, locators);
            if (reached.isEmpty() || localServices.contains(reached.get())) {
                return List.of();
            }
            String locator = locators.get(reached.get());
            return locator == null || locator.isBlank() ? List.of() : List.of(locator);
        }
        Set<String> own = new HashSet<>();
        Set<String> remote = new LinkedHashSet<>();
        Set<UUID> topics = new LinkedHashSet<>();
        for (KourierView.Entry request : KourierView.of(commits).latest(KourierPattern.KOURIER_REQUEST)) {
            topics.add(Ids.uuid(request.field(KourierPattern.KOURIER_REQUEST, "Request topic").getPublicId()));
        }
        for (UUID topic : topics) {
            for (CapabilityRegistry.Capability capability : registry.servicesFor(topic)) {
                String locator = capability.deliveryLocator();
                if (locator == null || locator.isBlank()) {
                    continue;
                }
                if (localServices.contains(capability.service())) {
                    own.add(locator);
                } else {
                    remote.add(locator);
                }
            }
        }
        remote.removeAll(own);
        return new ArrayList<>(remote);
    }

    /** The delivery folder of every service that handles a topic of a kourier's requests. */
    private Map<UUID, String> locators(List<Commit> commits) {
        Map<UUID, String> locators = new HashMap<>();
        for (KourierView.Entry request : KourierView.of(commits).latest(KourierPattern.KOURIER_REQUEST)) {
            UUID topic = Ids.uuid(request.field(KourierPattern.KOURIER_REQUEST, "Request topic").getPublicId());
            for (CapabilityRegistry.Capability capability : registry.servicesFor(topic)) {
                if (capability.deliveryLocator() != null && !capability.deliveryLocator().isBlank()) {
                    locators.putIfAbsent(capability.service(), capability.deliveryLocator());
                }
            }
        }
        return locators;
    }

    private List<UUID> drainNoticed() {
        List<UUID> drained = new ArrayList<>(noticed);
        drained.forEach(noticed::remove);
        return drained;
    }

    private static String message(Throwable e) {
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }
}
