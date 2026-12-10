package network.ike.kourier.node.app;

import network.ike.kourier.KourierException;
import network.ike.kourier.api.KourierTransport;
import network.ike.kourier.kernel.Kernel;
import network.ike.kourier.keys.FileKeyVault;
import network.ike.kourier.node.app.NodeSettings.Role;
import network.ike.kourier.node.file.FileKourierNode;
import network.ike.kourier.policy.EvreteTurnPolicy;
import network.ike.kourier.registry.LiveRegistry;
import network.ike.kourier.runner.PassReport;
import network.ike.kourier.runner.Phase;
import network.ike.kourier.runner.RunnerLoop;
import network.ike.kourier.runner.StationRunner;
import network.ike.kourier.station.scoring.ScoringHistory;
import network.ike.kourier.station.scoring.ScoringStation;
import network.ike.kourier.transport.FileKourierTransport;
import network.ike.kourier.transport.ScpKourierTransport;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * The running node of one machine: a file node, the stations the settings name, and a station
 * runner that makes a pass at the settings' interval.
 *
 * <p>Version 0 runs the scoring station and the kernel, where the node's settings give it those
 * roles. It takes in what arrives in the node's
 * delivery folder and delivers onward to the stations of other machines that its registry
 * names. It runs no mail adapter, language station or effector: those need a mail account and
 * a model key, and which account a node reads is not settled.
 *
 * <p>After every pass it writes the node's status file, which is how the node's command and the
 * Kourier Dashboard know the node is alive.
 */
public final class NodeService implements AutoCloseable {

    private final NodeHome home;
    private final NodeSettings settings;
    private final FileKourierNode node;
    private final EvreteTurnPolicy policy;
    private final StationRunner runner;
    private final Instant started;
    private RunnerLoop loop;

    /**
     * Opens the node of a home that has been set up.
     *
     * @param home the node's home
     * @throws KourierException if the home is not set up, the registry file cannot be read, or a
     *                          station of the settings has no key in the vault
     */
    public NodeService(NodeHome home) {
        if (!home.initialised()) {
            throw new KourierException("The node at " + home.folder() + " has not been created.");
        }
        this.home = home;
        this.settings = NodeSettings.read(home.settings());
        this.started = Instant.now();
        LiveRegistry registry = new LiveRegistry(home.registry(), UUID::equals);
        if (registry.lastLoadError().isPresent()) {
            throw registry.lastLoadError().get();
        }
        FileKeyVault vault = new FileKeyVault(home.keys());
        this.node = FileKourierNode.open(home.node(), registry);
        // The curator may be a station of another node: the fleet configuration names every one.
        Set<UUID> curators = new java.util.LinkedHashSet<>();
        if (java.nio.file.Files.isRegularFile(home.fleet())) {
            curators.addAll(FleetConfiguration.read(home.fleet()).curators());
        }
        UUID curator = settings.stations().get(Role.CURATOR);
        if (curator != null) {
            curators.add(curator);
        }
        this.policy = new EvreteTurnPolicy(curators);

        StationRunner.Builder builder = StationRunner.on(node, registry)
                .quietPeriod(settings.quietPeriod())
                .transports(NodeService.this::transport)
                .curators(curators);
        UUID scoring = settings.stations().get(Role.SCORING);
        if (scoring != null) {
            builder.station(Phase.CONTRIBUTE, ScoringStation.of(vault, scoring, ScoringHistory.of(node)));
        }
        UUID kernel = settings.stations().get(Role.KERNEL);
        if (kernel != null) {
            builder.station(Phase.CLOSE, new Kernel(vault.stationKey(kernel), policy, registry));
        }
        this.runner = builder.build();
    }

    /** A file locator is a folder on this machine; any other locator is a folder on another host. */
    private KourierTransport transport(String locator) {
        if (locator.startsWith("file:")) {
            return new FileKourierTransport();
        }
        return new ScpKourierTransport("/usr/bin/scp", "/usr/bin/ssh", home.spool(), Duration.ofMinutes(2));
    }

    /**
     * The node's settings.
     *
     * @return what the settings file said when the node was opened
     */
    public NodeSettings settings() {
        return settings;
    }

    /**
     * The file node.
     *
     * @return the node whose kouriers the stations are shown
     */
    public FileKourierNode node() {
        return node;
    }

    /**
     * Makes one pass now and writes the status file.
     *
     * @param now the time of the pass
     * @return what the pass did
     */
    public PassReport pass(Instant now) {
        PassReport report = runner.runOnce(now);
        writeStatus(report);
        return report;
    }

    /**
     * Starts making a pass at the settings' interval, until {@link #close()}.
     *
     * @param listener told what each pass did, after the status file is written
     */
    public synchronized void start(Consumer<PassReport> listener) {
        if (loop != null) {
            return;
        }
        loop = new RunnerLoop(runner, Clock.systemUTC(), settings.interval(), report -> {
            writeStatus(report);
            listener.accept(report);
        });
        loop.start();
    }

    private void writeStatus(PassReport report) {
        List<String> failures = new ArrayList<>();
        for (PassReport.Failure failure : report.failures()) {
            failures.add(failure.stage() + ": " + failure.message());
        }
        NodeInspection.writeRunning(home, ProcessHandle.current().pid(), started, report.now(), failures);
    }

    /**
     * Stops the passes and removes the status file, so the node no longer reads as running.
     */
    @Override
    public synchronized void close() {
        if (loop != null) {
            loop.close();
            loop = null;
        }
        policy.close();
        NodeInspection.clearRunning(home);
    }
}
