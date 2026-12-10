package network.ike.kourier.dashboard;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * What the window shows, kept current without JavaFX: the state of every machine's node, the
 * kouriers of the chosen machine, and the chain of the chosen kourier.
 *
 * <p>Each machine is read on a thread of its own, so a slow or unreachable machine delays no
 * other, and nothing here blocks its caller. A machine that was unreachable is tried again no
 * sooner than {@link #UNREACHABLE_RETRY} after the last try. The chosen kourier's chain is read
 * again when its count of commits changes. Listeners are told of every change, on whichever thread
 * made it.
 */
public final class FleetModel implements AutoCloseable {

    /** How often every machine is read again while the model is started. */
    public static final Duration POLL_INTERVAL = Duration.ofSeconds(5);

    /** How long an unreachable machine is left alone before it is tried again. */
    public static final Duration UNREACHABLE_RETRY = Duration.ofSeconds(30);

    /** How many lines of an install's output are kept for a machine. */
    public static final int INSTALL_LINES = 2000;

    /** Where a failure shown for a machine came from; each is cleared by the next success of its kind. */
    private enum Source {
        READING, KOURIERS, CHAIN, ACTION
    }

    private record Failure(String text, long order) {
    }

    /** What is kept for one machine. */
    private static final class Entry {
        private final Machine machine;
        private final Object lock = new Object();
        private final Map<Source, Failure> failures = new EnumMap<>(Source.class);
        private final List<String> installOutput = new ArrayList<>();
        private volatile MachineReading reading;
        private volatile Instant lastAttempt;
        private volatile NodeAction underWay;
        private volatile String lastAnswer = "";
        private CompletableFuture<Void> inFlight;
        private boolean again;

        private Entry(Machine machine) {
            this.machine = machine;
            this.reading = MachineReading.checking(machine);
        }
    }

    private final Fleet fleet;
    private final NodeClient client;
    private final InstantSource clock;
    private final Map<Machine, Entry> entries = new LinkedHashMap<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private final AtomicLong failureOrder = new AtomicLong();
    private final Object choice = new Object();
    private Machine chosen;
    private String chosenKourier;
    private List<KourierRow> kouriers = List.of();
    private String chain = "";
    private String chainOf;
    private int chainCommits = -1;
    private ScheduledExecutorService timer;

    /**
     * Creates the model of a fleet, on the system's clock.
     *
     * @param fleet  the machines
     * @param client asks their nodes
     */
    public FleetModel(Fleet fleet, NodeClient client) {
        this(fleet, client, InstantSource.system());
    }

    /**
     * Creates the model of a fleet.
     *
     * @param fleet  the machines
     * @param client asks their nodes
     * @param clock  tells the time, for leaving an unreachable machine alone
     */
    public FleetModel(Fleet fleet, NodeClient client, InstantSource clock) {
        this.fleet = Objects.requireNonNull(fleet, "fleet");
        this.client = Objects.requireNonNull(client, "client");
        this.clock = Objects.requireNonNull(clock, "clock");
        for (Machine machine : fleet.machines()) {
            entries.put(machine, new Entry(machine));
        }
    }

    /**
     * The machines, in the fleet's order.
     *
     * @return the machines
     */
    public List<Machine> machines() {
        return fleet.machines();
    }

    /**
     * Adds a listener told of every change, on whichever thread made it.
     *
     * @param listener the listener
     */
    public void addListener(Runnable listener) {
        listeners.add(Objects.requireNonNull(listener, "listener"));
    }

    /**
     * Removes a listener.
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

    private Entry entry(Machine machine) {
        Entry entry = entries.get(machine);
        if (entry == null) {
            throw new IllegalArgumentException(machine.host() + " is not a machine of this fleet");
        }
        return entry;
    }

    /**
     * What was last read of a machine.
     *
     * @param machine the machine
     * @return the reading; {@link NodeState#CHECKING} until the first reading ends
     */
    public MachineReading reading(Machine machine) {
        return entry(machine).reading;
    }

    /**
     * What is being done to a machine's node now.
     *
     * @param machine the machine
     * @return the action under way, empty when none is
     */
    public Optional<NodeAction> underWay(Machine machine) {
        return Optional.ofNullable(entry(machine).underWay);
    }

    /**
     * Whether an action may be offered for a machine now: it makes sense in the state of the
     * machine's node, and nothing else is being done to that node.
     *
     * @param machine the machine
     * @param action  the action
     * @return whether it may be offered
     */
    public boolean allowed(Machine machine, NodeAction action) {
        Entry entry = entry(machine);
        if (action == NodeAction.REFRESH) {
            return true;
        }
        return entry.underWay == null && action.allowedIn(entry.reading.state());
    }

    /**
     * The last failure of a machine that still stands: of reading it, of listing its kouriers, of
     * reading a chain, or of something done to its node. A failure is forgotten when the same thing
     * next succeeds.
     *
     * @param machine the machine
     * @return the failure in full, empty when there is none
     */
    public String failure(Machine machine) {
        Entry entry = entry(machine);
        synchronized (entry.lock) {
            Failure last = null;
            for (Failure failure : entry.failures.values()) {
                if (last == null || failure.order() > last.order()) {
                    last = failure;
                }
            }
            return last == null ? "" : last.text();
        }
    }

    private void fail(Entry entry, Source source, String text) {
        synchronized (entry.lock) {
            if (text == null || text.isBlank()) {
                entry.failures.remove(source);
            } else {
                Failure before = entry.failures.get(source);
                // The same failure read again keeps its place, so an older one does not hide a newer.
                if (before == null || !before.text().equals(text)) {
                    entry.failures.put(source, new Failure(text, failureOrder.incrementAndGet()));
                }
            }
        }
    }

    /**
     * What the last thing done to a machine's node answered, such as the line {@code start} printed.
     *
     * @param machine the machine
     * @return the answer, empty when nothing was done or it failed
     */
    public String lastAnswer(Machine machine) {
        return entry(machine).lastAnswer;
    }

    /**
     * The lines the last install on a machine printed, as far as they have arrived.
     *
     * @param machine the machine
     * @return the lines, the last {@value #INSTALL_LINES} of them
     */
    public List<String> installOutput(Machine machine) {
        Entry entry = entry(machine);
        synchronized (entry.lock) {
            return List.copyOf(entry.installOutput);
        }
    }

    /**
     * The chosen machine.
     *
     * @return the machine, empty when none is chosen
     */
    public Optional<Machine> chosen() {
        synchronized (choice) {
            return Optional.ofNullable(chosen);
        }
    }

    /**
     * Chooses a machine: its kouriers are listed from now on, and it is read at once.
     *
     * @param machine the machine, or null for none
     */
    public void choose(Machine machine) {
        synchronized (choice) {
            if (Objects.equals(chosen, machine)) {
                return;
            }
            chosen = machine;
            kouriers = List.of();
            chosenKourier = null;
            chain = "";
            chainOf = null;
            chainCommits = -1;
        }
        changed();
        if (machine != null) {
            refresh(machine);
        }
    }

    /**
     * The kouriers of the chosen machine's node.
     *
     * @return the kouriers, empty when no machine is chosen or its node holds none
     */
    public List<KourierRow> kouriers() {
        synchronized (choice) {
            return kouriers;
        }
    }

    /**
     * The chosen kourier.
     *
     * @return its UUID, empty when none is chosen
     */
    public Optional<String> chosenKourier() {
        synchronized (choice) {
            return Optional.ofNullable(chosenKourier);
        }
    }

    /**
     * Chooses a kourier of the chosen machine: its chain is read now, and again whenever its count
     * of commits changes.
     *
     * @param kourier the kourier's UUID, or null for none
     * @return completes when the chain has been read, or at once when there is nothing to read
     */
    public CompletableFuture<Void> chooseKourier(String kourier) {
        Machine machine;
        synchronized (choice) {
            if (Objects.equals(chosenKourier, kourier)) {
                return CompletableFuture.completedFuture(null);
            }
            chosenKourier = kourier;
            if (!Objects.equals(chainOf, kourier)) {
                chain = "";
                chainOf = null;
                chainCommits = -1;
            }
            machine = chosen;
        }
        changed();
        if (machine == null || kourier == null) {
            return CompletableFuture.completedFuture(null);
        }
        Entry entry = entry(machine);
        CompletableFuture<Void> done = new CompletableFuture<>();
        Thread.ofVirtual().name("kourier-chain-" + machine.host()).start(() -> {
            try {
                readChain(entry);
            } finally {
                done.complete(null);
                changed();
            }
        });
        return done;
    }

    /**
     * The chain of the chosen kourier, as its node printed it.
     *
     * @return the text, empty when no kourier is chosen or its chain has not been read
     */
    public String chain() {
        synchronized (choice) {
            return chain;
        }
    }

    /**
     * Reads, once, every machine that is due: all of them, but for one being read already and one
     * that was unreachable less than {@link #UNREACHABLE_RETRY} ago. It returns at once.
     *
     * @return completes when every reading this call started has ended
     */
    public CompletableFuture<Void> poll() {
        List<CompletableFuture<Void>> started = new ArrayList<>();
        Instant now = clock.instant();
        for (Entry entry : entries.values()) {
            synchronized (entry.lock) {
                if (entry.inFlight != null) {
                    continue;
                }
            }
            Instant last = entry.lastAttempt;
            if (entry.reading.state() == NodeState.UNREACHABLE && last != null
                    && Duration.between(last, now).compareTo(UNREACHABLE_RETRY) < 0) {
                continue;
            }
            started.add(refresh(entry.machine));
        }
        return CompletableFuture.allOf(started.toArray(CompletableFuture[]::new));
    }

    /**
     * Reads one machine now, whenever it was last tried. When it is being read already, it is read
     * once more after that reading, so that what is shown is no older than this call.
     *
     * @param machine the machine
     * @return completes when the machine has been read
     */
    public CompletableFuture<Void> refresh(Machine machine) {
        Entry entry = entry(machine);
        CompletableFuture<Void> done;
        synchronized (entry.lock) {
            if (entry.inFlight != null) {
                entry.again = true;
                return entry.inFlight;
            }
            done = new CompletableFuture<>();
            entry.inFlight = done;
        }
        Thread.ofVirtual().name("kourier-read-" + machine.host()).start(() -> {
            try {
                boolean more = true;
                while (more) {
                    try {
                        readOnce(entry);
                    } catch (RuntimeException e) {
                        fail(entry, Source.READING, "Reading " + machine.host() + " failed: " + e);
                    }
                    changed();
                    synchronized (entry.lock) {
                        more = entry.again;
                        entry.again = false;
                        if (!more) {
                            entry.inFlight = null;
                        }
                    }
                }
            } finally {
                synchronized (entry.lock) {
                    entry.inFlight = null;
                }
                done.complete(null);
            }
        });
        return done;
    }

    private void readOnce(Entry entry) {
        entry.lastAttempt = clock.instant();
        MachineReading reading = client.read(entry.machine);
        entry.lastAttempt = clock.instant();
        entry.reading = reading;
        fail(entry, Source.READING, reading.failure());
        if (!isChosen(entry.machine)) {
            return;
        }
        if (reading.state() != NodeState.STOPPED && reading.state() != NodeState.RUNNING) {
            synchronized (choice) {
                if (entry.machine.equals(chosen)) {
                    kouriers = List.of();
                }
            }
            fail(entry, Source.KOURIERS, null);
            return;
        }
        try {
            List<KourierRow> rows = client.kouriers(entry.machine);
            synchronized (choice) {
                if (entry.machine.equals(chosen)) {
                    kouriers = rows;
                }
            }
            fail(entry, Source.KOURIERS, null);
        } catch (NodeException e) {
            fail(entry, Source.KOURIERS, e.getMessage());
            return;
        }
        readChain(entry);
    }

    private boolean isChosen(Machine machine) {
        synchronized (choice) {
            return machine.equals(chosen);
        }
    }

    /** Reads the chosen kourier's chain when it has not been read, or its commits have changed. */
    private void readChain(Entry entry) {
        String kourier;
        int commits = -1;
        synchronized (choice) {
            if (!entry.machine.equals(chosen) || chosenKourier == null) {
                return;
            }
            kourier = chosenKourier;
            for (KourierRow row : kouriers) {
                if (row.kourier().equals(kourier)) {
                    commits = row.commits();
                }
            }
            if (kourier.equals(chainOf) && commits == chainCommits) {
                return;
            }
        }
        try {
            String text = client.show(entry.machine, kourier);
            synchronized (choice) {
                if (entry.machine.equals(chosen) && kourier.equals(chosenKourier)) {
                    chain = text;
                    chainOf = kourier;
                    chainCommits = commits;
                }
            }
            fail(entry, Source.CHAIN, null);
        } catch (NodeException e) {
            fail(entry, Source.CHAIN, e.getMessage());
        }
    }

    /**
     * Does something to a machine's node, off the caller's thread, then reads the machine again.
     * It is refused, as a failure of the machine, while something else is being done to that node.
     *
     * @param machine the machine
     * @param action  what to do
     * @return completes with whether it succeeded, once the machine has been read again
     */
    public CompletableFuture<Boolean> perform(Machine machine, NodeAction action) {
        Entry entry = entry(machine);
        if (action == NodeAction.REFRESH) {
            return refresh(machine).thenApply(nothing -> Boolean.TRUE);
        }
        synchronized (entry.lock) {
            if (entry.underWay != null) {
                String busy = entry.underWay.underWay();
                fail(entry, Source.ACTION, action.label(entry.reading.state()) + " was not run on " + machine.host()
                        + ": " + busy.toLowerCase(java.util.Locale.ROOT) + " is still under way there.");
                changed();
                return CompletableFuture.completedFuture(Boolean.FALSE);
            }
            entry.underWay = action;
            entry.failures.remove(Source.ACTION);
            entry.lastAnswer = "";
            if (action == NodeAction.INSTALL) {
                entry.installOutput.clear();
            }
        }
        changed();
        CompletableFuture<Boolean> done = new CompletableFuture<>();
        Thread.ofVirtual().name("kourier-" + action.name().toLowerCase(java.util.Locale.ROOT) + "-" + machine.host())
                .start(() -> {
                    boolean succeeded = false;
                    try {
                        String answer = switch (action) {
                            case INSTALL -> {
                                client.install(machine, line -> installLine(entry, line));
                                yield "The node was installed on " + machine.host() + ".";
                            }
                            case INITIALISE -> client.init(machine);
                            case START -> client.start(machine);
                            case STOP -> client.stop(machine);
                            case LAUNCH_EXAMPLE -> "Example kourier " + client.launchExample(machine);
                            case LAUNCH_FAILSAFE, LAUNCH_APPROVAL, LAUNCH_INFORMATION, LAUNCH_JUNK,
                                 LAUNCH_CRITICAL -> action.label(NodeState.RUNNING) + " launched as kourier "
                                    + client.launchTest(machine, action.testAgent().orElseThrow());
                            case REFRESH -> "";
                        };
                        entry.lastAnswer = answer;
                        succeeded = true;
                    } catch (NodeException e) {
                        fail(entry, Source.ACTION, e.getMessage());
                    } catch (RuntimeException e) {
                        fail(entry, Source.ACTION, action.label(entry.reading.state()) + " failed on "
                                + machine.host() + ": " + e);
                    } finally {
                        entry.underWay = null;
                        changed();
                        boolean result = succeeded;
                        refresh(machine).whenComplete((nothing, failure) -> done.complete(result));
                    }
                });
        return done;
    }

    private void installLine(Entry entry, String line) {
        synchronized (entry.lock) {
            entry.installOutput.add(line);
            if (entry.installOutput.size() > INSTALL_LINES) {
                entry.installOutput.remove(0);
            }
        }
        changed();
    }

    /**
     * Starts reading every machine now and every {@link #POLL_INTERVAL} after, until
     * {@link #stop()}. Starting a started model changes nothing.
     */
    public synchronized void start() {
        if (timer != null) {
            return;
        }
        timer = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "kourier-dashboard-poll");
            thread.setDaemon(true);
            return thread;
        });
        timer.scheduleWithFixedDelay(() -> {
            try {
                poll();
            } catch (RuntimeException e) {
                // The next round tries again.
            }
        }, 0, POLL_INTERVAL.toMillis(), TimeUnit.MILLISECONDS);
    }

    /** Stops reading the machines by itself. Readings under way end on their own. */
    public synchronized void stop() {
        if (timer != null) {
            timer.shutdownNow();
            timer = null;
        }
    }

    /**
     * Whether the model is reading the machines by itself.
     *
     * @return whether it is started
     */
    public synchronized boolean started() {
        return timer != null;
    }

    /** Stops the model, as {@link #stop()} does. */
    @Override
    public void close() {
        stop();
    }
}
