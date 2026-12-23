package network.ike.kourier.station.app;

import java.util.function.Supplier;
import network.ike.kourier.mail.pictures.PictureFetcher;
import network.ike.kourier.KourierException;
import network.ike.kourier.api.KourierTransport;
import network.ike.kourier.kernel.Kernel;
import network.ike.kourier.keys.FileKeyVault;
import network.ike.kourier.mail.imap.ImapMailAdapter;
import network.ike.kourier.mail.imap.MailLaunchService;
import network.ike.kourier.station.app.StationSettings.ServiceKind;
import network.ike.kourier.station.file.FileKourierStation;
import network.ike.kourier.policy.EvreteTurnPolicy;
import network.ike.kourier.registry.LiveRegistry;
import network.ike.kourier.runner.PassReport;
import network.ike.kourier.runner.Phase;
import network.ike.kourier.runner.RunnerLoop;
import network.ike.kourier.runner.StationRunner;
import network.ike.kourier.service.scoring.ScoringHistory;
import network.ike.kourier.service.scoring.ScoringService;
import network.ike.kourier.transport.FileKourierTransport;
import network.ike.kourier.transport.ScpKourierTransport;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * The running station of one machine: a file station, the services the settings name, and a service
 * runner that makes a pass at the settings' interval.
 *
 * <p>Version 0 runs the scoring service and the kernel, where the station's settings give it those
 * roles. It takes in what arrives in the station's
 * delivery folder and delivers onward to the services of other machines that its registry
 * names.
 *
 * <p>A station whose home has a mail file ({@link StationHome#mail()}) also reads that mailbox with
 * its mail adapter service: at the mailbox's interval it launches a kourier for each new message.
 * It reads the mailbox and never changes it, and the password comes from the Keychain at each
 * sign-in. A station with no mail file reads no mailbox.
 *
 * <p>It runs no language service and no effector: no message is sent to a model, and nothing is
 * done to a message in the mail store, until the owner decides that.
 *
 * <p>After every pass it writes the station's status file, which is how the station's command and the
 * Kourier Dashboard know the station is alive.
 */
public final class StationProgram implements AutoCloseable {

    private final StationHome home;
    private final StationSettings settings;
    private final FileKourierStation station;
    private final EvreteTurnPolicy policy;
    private final StationRunner runner;
    private final Instant started;
    private final StationPictures.Arrival pictures;
    private RunnerLoop loop;

    /**
     * Opens the station of a home that has been set up.
     *
     * @param home the station's home
     * @throws KourierException if the home is not set up, the registry file or the mail file cannot
     *                          be read, or a service of the settings has no key in the vault
     */
    public StationProgram(StationHome home) {
        this(home, null);
    }

    /**
     * Opens the station of a home that has been set up, reading a mailbox's password with a given
     * {@code security} executable.
     *
     * @param home     the station's home
     * @param security the {@code security} executable, or null for the system's
     * @throws KourierException if the home is not set up, the registry file or the mail file cannot
     *                          be read, or a service of the settings has no key in the vault
     */
    StationProgram(StationHome home, String security) {
        this(home, security, PictureFetcher::ofTheInternet);
    }

    /**
     * Opens the station of a home that has been set up, reading a mailbox's password with a given
     * {@code security} executable and fetching pictures with given fetchers.
     *
     * @param home     the station's home
     * @param security the {@code security} executable, or null for the system's
     * @param fetchers makes a picture fetcher, when the station needs one
     * @throws KourierException if the home is not set up, the registry file or the mail file cannot
     *                          be read, or a service of the settings has no key in the vault
     */
    StationProgram(StationHome home, String security, Supplier<PictureFetcher> fetchers) {
        if (!home.initialised()) {
            throw new KourierException("The station at " + home.folder() + " has not been created.");
        }
        this.home = home;
        this.settings = StationSettings.read(home.settings());
        this.started = Instant.now();
        LiveRegistry registry = new LiveRegistry(home.registry(), UUID::equals);
        if (registry.lastLoadError().isPresent()) {
            throw registry.lastLoadError().get();
        }
        FileKeyVault vault = new FileKeyVault(home.keys());
        this.station = FileKourierStation.open(home.station(), registry);
        // The curator may be a service of another station: the fleet configuration names every one.
        Set<UUID> curators = new java.util.LinkedHashSet<>();
        if (java.nio.file.Files.isRegularFile(home.fleet())) {
            curators.addAll(FleetConfiguration.read(home.fleet()).curators());
        }
        UUID curator = settings.services().get(ServiceKind.CURATOR);
        if (curator != null) {
            curators.add(curator);
        }
        this.policy = new EvreteTurnPolicy(curators);

        StationRunner.Builder builder = StationRunner.on(station, registry)
                .quietPeriod(settings.quietPeriod())
                .transports(StationProgram.this::transport)
                .curators(curators);
        Optional<StationMail> mail = StationMail.read(home.mail());
        if (mail.isPresent()) {
            UUID adapter = settings.services().get(ServiceKind.MAIL_ADAPTER);
            if (adapter == null) {
                throw new KourierException("The station at " + home.folder()
                        + " has a mail file and no mail adapter service to read the mailbox with.");
            }
            MailLaunchService launching = new MailLaunchService(
                    new ImapMailAdapter(mail.get().imap(), KeychainPassword.of(security, mail.get())), registry,
                    vault.serviceKey(adapter), policy.policy(), settings.hopBudget(), station);
            builder.launcher(adapter, new MailScan(launching, mail.get(), home.mailState()));
        }
        UUID scoring = settings.services().get(ServiceKind.SCORING);
        if (scoring != null) {
            builder.service(Phase.CONTRIBUTE, ScoringService.of(vault, scoring, ScoringHistory.of(station)));
        }
        UUID kernel = settings.services().get(ServiceKind.KERNEL);
        if (kernel != null) {
            builder.service(Phase.CLOSE, new Kernel(vault.serviceKey(kernel), policy, registry));
        }
        this.runner = builder.build();
        // Only a station with the curator's key can open a message to see its pictures.
        this.pictures = curator == null ? null : new StationPictures.Arrival(home, station, fetchers);
    }

    /**
     * The SSH options a station delivers with: the fleet key, and no SSH agent, so a delivery
     * never waits for a password manager's approval, and a host that cannot be reached fails in
     * seconds. Without a fleet key, SSH's own configuration decides, with no agent all the same.
     *
     * @param home the user's home folder
     * @return the options for every {@code scp} and {@code ssh} command
     */
    static List<String> fleetKeyOptions(Path home) {
        Path key = home.resolve(".ssh").resolve("id_ed25519_fleet");
        List<String> options = new ArrayList<>();
        if (Files.isRegularFile(key)) {
            options.addAll(List.of("-i", key.toString(), "-o", "IdentitiesOnly=yes"));
        }
        options.addAll(List.of("-o", "IdentityAgent=none", "-o", "ConnectTimeout=10"));
        return List.copyOf(options);
    }

    /** A file locator is a folder on this machine; any other locator is a folder on another host. */
    private KourierTransport transport(String locator) {
        if (locator.startsWith("file:")) {
            return new FileKourierTransport();
        }
        return new ScpKourierTransport("/usr/bin/scp", "/usr/bin/ssh", home.spool(), Duration.ofMinutes(2),
                fleetKeyOptions(Path.of(System.getProperty("user.home"))));
    }

    /**
     * The station's settings.
     *
     * @return what the settings file said when the station was opened
     */
    public StationSettings settings() {
        return settings;
    }

    /**
     * The file station.
     *
     * @return the station whose kouriers the services are shown
     */
    public FileKourierStation station() {
        return station;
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
     * Starts making a pass at the settings' interval, until {@link #close()}. The status file is
     * written at once, with no last pass, so the station reads as running while its first pass is
     * under way: a first pass that reads a mailbox or delivers to other machines can take a while.
     *
     * @param listener told what each pass did, after the status file is written
     */
    public synchronized void start(Consumer<PassReport> listener) {
        if (loop != null) {
            return;
        }
        StationInspection.writeRunning(home, ProcessHandle.current().pid(), started, null, List.of());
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
        if (pictures != null) {
            failures.addAll(pictures.after(report));
        }
        StationInspection.writeRunning(home, ProcessHandle.current().pid(), started, report.now(), failures);
    }

    /**
     * Stops the passes and removes the status file, so the station no longer reads as running.
     */
    @Override
    public synchronized void close() {
        if (loop != null) {
            loop.close();
            loop = null;
        }
        if (pictures != null) {
            pictures.close();
        }
        policy.close();
        StationInspection.clearRunning(home);
    }
}
