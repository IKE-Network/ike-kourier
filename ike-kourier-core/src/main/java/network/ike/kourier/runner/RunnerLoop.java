package network.ike.kourier.runner;

import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Calls {@link StationRunner#runOnce} with a clock's time, again and again with a fixed wait
 * between passes, on one thread of its own, until it is closed. It is optional: a caller that
 * decides for itself when to make a pass needs only the runner.
 */
public final class RunnerLoop implements AutoCloseable {

    private final StationRunner runner;
    private final Clock clock;
    private final Duration interval;
    private final Consumer<PassReport> listener;
    private final ScheduledExecutorService executor;
    private volatile RuntimeException lastError;
    private boolean started;

    /**
     * Creates a loop. Nothing runs until {@link #start()}.
     *
     * @param runner   the runner to drive
     * @param clock    where the time of each pass is read
     * @param interval the wait between the end of one pass and the start of the next, positive
     * @param listener told the report of each pass, on the loop's thread
     */
    public RunnerLoop(StationRunner runner, Clock clock, Duration interval, Consumer<PassReport> listener) {
        this.runner = Objects.requireNonNull(runner, "runner");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.interval = Objects.requireNonNull(interval, "interval");
        this.listener = Objects.requireNonNull(listener, "listener");
        if (interval.isZero() || interval.isNegative()) {
            throw new IllegalArgumentException("The interval between passes is positive.");
        }
        this.executor = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "kourier-runner-loop");
            thread.setDaemon(true);
            return thread;
        });
    }

    /**
     * Starts the passes. The first begins at once. A second call does nothing.
     */
    public synchronized void start() {
        if (started || executor.isShutdown()) {
            return;
        }
        started = true;
        executor.scheduleWithFixedDelay(this::pass, 0, interval.toNanos(), TimeUnit.NANOSECONDS);
    }

    private void pass() {
        try {
            listener.accept(runner.runOnce(clock.instant()));
        } catch (RuntimeException e) {
            // The loop goes on: the next pass may succeed.
            lastError = e;
        }
    }

    /**
     * The latest exception a pass or the listener threw. The runner reports what its services
     * and transports throw in its pass report, so this is something else, such as a station whose
     * folder cannot be read.
     *
     * @return the exception, or empty when no pass has thrown
     */
    public Optional<RuntimeException> lastError() {
        return Optional.ofNullable(lastError);
    }

    /**
     * Stops the loop and waits for a pass that is running to end. No pass begins after this
     * returns.
     */
    @Override
    public void close() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(1, TimeUnit.MINUTES)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
