package network.ike.kourier.dashboard;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Whether a newer Kourier Dashboard is released, and updating to it: what the window's
 * <em>Update and restart</em> shows and does. It asks GitHub when started and every
 * {@link #CHECK_INTERVAL} after. A dashboard that is not an installed application is never
 * offered an update.
 */
public final class DashboardUpdate implements AutoCloseable {

    /** How often GitHub is asked again. */
    public static final Duration CHECK_INTERVAL = Duration.ofHours(1);

    /** Replaces the running dashboard with a staged one and ends this one. */
    @FunctionalInterface
    public interface Restart {

        /**
         * Starts the helper that moves the staged application in, then quits the dashboard.
         *
         * @param placement where the update goes
         * @param staged    the new application
         * @throws IOException if the helper cannot be started; the dashboard then keeps running
         */
        void restart(SelfUpdate.Placement placement, Path staged) throws IOException;
    }

    private final Optional<SelfUpdate.Running> running;
    private final HttpClient http;
    private final URI api;
    private final Path home;
    private final SelfUpdate.Gatekeeper gatekeeper;
    private final Restart restart;
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private volatile SelfUpdate.Release offered;
    private volatile String underWay;
    private volatile String failure = "";
    private ScheduledExecutorService timer;

    /**
     * Creates the update of a dashboard.
     *
     * @param running    the running dashboard, empty when it is not an installed application
     * @param http       asks GitHub and downloads; it must follow redirects
     * @param api        where the latest release is asked for, {@link SelfUpdate#LATEST} but for tests
     * @param home       the person's home folder
     * @param gatekeeper what must accept a downloaded application
     * @param restart    moves the new application in and quits
     */
    public DashboardUpdate(Optional<SelfUpdate.Running> running, HttpClient http, URI api, Path home,
                           SelfUpdate.Gatekeeper gatekeeper, Restart restart) {
        this.running = running;
        this.http = http;
        this.api = api;
        this.home = home;
        this.gatekeeper = gatekeeper;
        this.restart = restart;
    }

    /**
     * The update of the dashboard this process runs as, from GitHub, checked by macOS, that
     * starts the helper and then runs {@code quit}.
     *
     * @param quit ends the dashboard, on whatever thread it is called
     * @return the update
     */
    public static DashboardUpdate ofThisDashboard(Runnable quit) {
        HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(10)).build();
        Path home = Path.of(System.getProperty("user.home"));
        return new DashboardUpdate(SelfUpdate.running(), http, SelfUpdate.LATEST, home,
                SelfUpdate.Gatekeeper.macOS(), (placement, staged) -> {
                    SelfUpdate.swap(placement, staged, ProcessHandle.current().pid(),
                            SelfUpdate.relaunch(placement.target()),
                            placement.work().resolve("update.log"));
                    quit.run();
                });
    }

    /**
     * Tells a listener, on a thread of this update, whenever what it shows changes.
     *
     * @param listener the listener
     */
    public void addListener(Runnable listener) {
        listeners.add(listener);
    }

    /**
     * Stops telling a listener.
     *
     * @param listener the listener
     */
    public void removeListener(Runnable listener) {
        listeners.remove(listener);
    }

    private void changed() {
        for (Runnable listener : listeners) {
            listener.run();
        }
    }

    /**
     * The running dashboard.
     *
     * @return it, empty when this is not an installed application
     */
    public Optional<SelfUpdate.Running> running() {
        return running;
    }

    /**
     * The newer release on offer.
     *
     * @return it, empty when the dashboard is the newest or GitHub has not answered
     */
    public Optional<SelfUpdate.Release> offered() {
        return Optional.ofNullable(offered);
    }

    /**
     * What is being done, such as downloading.
     *
     * @return the words, empty when nothing is
     */
    public Optional<String> underWay() {
        return Optional.ofNullable(underWay);
    }

    /**
     * Why the last check or update failed.
     *
     * @return the words, empty when it did not
     */
    public String failure() {
        return failure;
    }

    /**
     * Asks GitHub for the latest release, off the caller's thread; a newer one is then offered.
     * A failure to ask is kept, not thrown.
     *
     * @return completes with the release on offer, if any
     */
    public CompletableFuture<Optional<SelfUpdate.Release>> check() {
        CompletableFuture<Optional<SelfUpdate.Release>> done = new CompletableFuture<>();
        if (running.isEmpty()) {
            done.complete(Optional.empty());
            return done;
        }
        Thread.ofVirtual().name("kourier-dashboard-update-check").start(() -> {
            try {
                Optional<SelfUpdate.Release> latest = SelfUpdate.latest(http, api);
                offered = latest.filter(release -> SelfUpdate.compare(release.version(),
                        running.get().version()) > 0).orElse(null);
                if (underWay == null) {
                    failure = "";
                }
            } catch (IOException | RuntimeException e) {
                failure = "Could not ask GitHub for a newer dashboard: " + e.getMessage();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                changed();
                done.complete(Optional.ofNullable(offered));
            }
        });
        return done;
    }

    /**
     * Downloads, checks and stages the release on offer, off the caller's thread, then restarts
     * into it. Nothing is replaced unless every check passes; a failure is kept and the
     * dashboard keeps running.
     *
     * @return completes with whether the restart was begun
     */
    public CompletableFuture<Boolean> update() {
        CompletableFuture<Boolean> done = new CompletableFuture<>();
        SelfUpdate.Release release = offered;
        synchronized (this) {
            if (release == null || running.isEmpty() || underWay != null) {
                done.complete(false);
                return done;
            }
            underWay = "Updating to " + release.version();
        }
        failure = "";
        changed();
        Thread.ofVirtual().name("kourier-dashboard-update").start(() -> {
            boolean begun = false;
            try {
                SelfUpdate.Placement placement = SelfUpdate.place(running.get(), home);
                Path staged = SelfUpdate.stage(http, release, placement, gatekeeper, words -> {
                    underWay = words.replace(" …", "");
                    changed();
                });
                underWay = "Restarting into " + release.version();
                changed();
                restart.restart(placement, staged);
                begun = true;
            } catch (IOException | RuntimeException e) {
                failure = "The dashboard was not updated: " + e.getMessage();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                failure = "The dashboard was not updated: interrupted.";
            } finally {
                if (!begun) {
                    underWay = null;
                }
                changed();
                done.complete(begun);
            }
        });
        return done;
    }

    /** Checks now and every {@link #CHECK_INTERVAL} after, until closed. Starting twice changes nothing. */
    public synchronized void start() {
        if (timer != null || running.isEmpty()) {
            return;
        }
        timer = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "kourier-dashboard-update-timer");
            thread.setDaemon(true);
            return thread;
        });
        timer.scheduleWithFixedDelay(this::check, 0, CHECK_INTERVAL.toMillis(), TimeUnit.MILLISECONDS);
    }

    /** Stops checking. */
    @Override
    public synchronized void close() {
        if (timer != null) {
            timer.shutdownNow();
            timer = null;
        }
    }
}
