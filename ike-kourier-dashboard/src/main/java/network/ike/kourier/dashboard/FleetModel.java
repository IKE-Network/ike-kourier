package network.ike.kourier.dashboard;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * What the window shows, kept current without JavaFX: the state of every machine and of every
 * station on it, which stations are in the fleet, the kouriers of the chosen station, and the chain of the
 * chosen kourier.
 *
 * <p>Each machine is read on a thread of its own, with one run of {@code stations}, so a slow or
 * unreachable machine delays no other, and nothing here blocks its caller. A machine that was
 * unreachable is tried again no sooner than {@link #UNREACHABLE_RETRY} after the last try. Only
 * the chosen station is asked for its kouriers, and the chosen kourier's chain is read again when its
 * count of commits changes. Everything done to a machine, a station or the fleet is done off the
 * caller's thread and followed by a reading. Listeners are told of every change, on whichever
 * thread made it.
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
        private volatile StationAction underWay;
        private volatile String underWayStation;
        private volatile String lastAnswer = "";
        private CompletableFuture<Void> inFlight;
        private boolean again;

        private Entry(Machine machine) {
            this.machine = machine;
            this.reading = MachineReading.checking(machine);
        }
    }

    private final Fleet fleet;
    private final StationClient client;
    private final FleetMembers members;
    private final FleetOperations operations;
    private final InstantSource clock;
    private final Map<Machine, Entry> entries = new LinkedHashMap<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private final AtomicLong failureOrder = new AtomicLong();
    private final Object choice = new Object();
    private final Object actions = new Object();
    private Machine chosenMachine;
    private String chosenStation;
    private String chosenKourier;
    private List<KourierRow> kouriers = List.of();
    private String chain = "";
    private String chainOf;
    private int chainCommits = -1;
    private volatile String fleetUnderWay;
    private volatile String fleetAnswer = "";
    private volatile String fleetFailure = "";
    private volatile String membersFailure = "";
    private volatile List<FleetMembers.Member> memberList = List.of();
    private ScheduledExecutorService timer;

    /**
     * Creates the model of a fleet, on the system's clock.
     *
     * @param fleet   the machines
     * @param client  asks their stations
     * @param members which stations the fleet has
     */
    public FleetModel(Fleet fleet, StationClient client, FleetMembers members) {
        this(fleet, client, members, InstantSource.system());
    }

    /**
     * Creates the model of a fleet.
     *
     * @param fleet   the machines
     * @param client  asks their stations
     * @param members which stations the fleet has
     * @param clock   tells the time, for leaving an unreachable machine alone
     */
    public FleetModel(Fleet fleet, StationClient client, FleetMembers members, InstantSource clock) {
        this.fleet = Objects.requireNonNull(fleet, "fleet");
        this.client = Objects.requireNonNull(client, "client");
        this.members = Objects.requireNonNull(members, "members");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.operations = new FleetOperations(fleet, client, members);
        for (Machine machine : fleet.machines()) {
            entries.put(machine, new Entry(machine));
        }
        readMembers();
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
     * The machine the dashboard runs on.
     *
     * @return this machine
     */
    public Machine local() {
        return fleet.local();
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
     * @return the reading; {@link MachineState#CHECKING} until the first reading ends
     */
    public MachineReading reading(Machine machine) {
        return entry(machine).reading;
    }

    /**
     * What was last read of a station.
     *
     * @param station the station
     * @return its status, empty when its machine has no station of that name as far as is known
     */
    public Optional<StationStatus> status(StationRef station) {
        return entry(station.machine()).reading.station(station.station());
    }

    /**
     * Whether a station is in the fleet, as the dashboard's list of the fleet's stations has it.
     *
     * @param station the station
     * @return whether the list names it
     */
    public boolean inFleet(StationRef station) {
        return memberList.stream().anyMatch(member -> member.is(station.machine().host(), station.station()));
    }

    /**
     * The stations of the fleet, as last read from the dashboard's list.
     *
     * @return the stations
     */
    public List<FleetMembers.Member> members() {
        return memberList;
    }

    private void readMembers() {
        try {
            memberList = members.read();
            membersFailure = "";
        } catch (StationException e) {
            membersFailure = e.getMessage();
        }
    }

    /**
     * The machines a station can be added to now: those whose station software answered.
     *
     * @return the machines, in the fleet's order
     */
    public List<Machine> machinesForANewStation() {
        List<Machine> ready = new ArrayList<>();
        for (Entry entry : entries.values()) {
            if (entry.reading.state() == MachineState.INSTALLED) {
                ready.add(entry.machine);
            }
        }
        return List.copyOf(ready);
    }

    /**
     * What is being done to a machine, or to a station on it, now.
     *
     * @param machine the machine
     * @return the action under way, empty when none is
     */
    public Optional<StationAction> underWay(Machine machine) {
        return Optional.ofNullable(entry(machine).underWay);
    }

    /**
     * What is being done to one station now.
     *
     * @param station the station
     * @return the action under way on that station, empty when none is
     */
    public Optional<StationAction> underWay(StationRef station) {
        Entry entry = entry(station.machine());
        StationAction action = entry.underWay;
        return action != null && station.station().equals(entry.underWayStation) ? Optional.of(action) : Optional.empty();
    }

    /**
     * What is being done to the fleet as a whole now.
     *
     * @return the words, such as "Applying the configuration"; empty when nothing is
     */
    public Optional<String> fleetUnderWay() {
        return Optional.ofNullable(fleetUnderWay);
    }

    /**
     * Whether an action on a machine may be offered now: it makes sense in the machine's state,
     * and nothing else is being done to that machine or to the fleet.
     *
     * @param machine the machine
     * @param action  the action
     * @return whether it may be offered; never for an action on a station
     */
    public boolean allowed(Machine machine, StationAction action) {
        Entry entry = entry(machine);
        if (action == StationAction.REFRESH) {
            return true;
        }
        return entry.underWay == null && fleetUnderWay == null && action.allowedOn(entry.reading.state());
    }

    /**
     * Whether an action on a station may be offered now: the station is there, the action makes sense
     * for it, and nothing else is being done to its machine or to the fleet.
     *
     * @param station   the station
     * @param action the action
     * @return whether it may be offered
     */
    public boolean allowed(StationRef station, StationAction action) {
        Entry entry = entry(station.machine());
        if (action == StationAction.REFRESH) {
            return true;
        }
        if (action.ofMachine() || entry.underWay != null || fleetUnderWay != null
                || entry.reading.state() != MachineState.INSTALLED) {
            return false;
        }
        Optional<StationStatus> status = entry.reading.station(station.station());
        return status.isPresent() && action.allowedFor(status.get(), inFleet(station));
    }

    /**
     * Whether an action on the fleet may be offered now: nothing else is being done, and there is
     * something for it to act on. The test fleet is offered when this Mac has the station software,
     * a new station when any machine has, and the configuration when the fleet has a station.
     *
     * @param action the action
     * @return whether it may be offered
     */
    public boolean allowed(FleetAction action) {
        if (fleetUnderWay != null || entries.values().stream().anyMatch(entry -> entry.underWay != null)) {
            return false;
        }
        return switch (action) {
            case CREATE_TEST_FLEET -> entry(fleet.local()).reading.state() == MachineState.INSTALLED;
            case ADD_STATION -> !machinesForANewStation().isEmpty();
            case APPLY -> !memberList.isEmpty();
            case UPDATE_FLEET -> entries.values().stream()
                    .anyMatch(entry -> entry.reading.state() == MachineState.INSTALLED);
        };
    }

    /**
     * The last failure of a machine that still stands: of reading it, of listing a station's kouriers,
     * of reading a chain, or of something done to it or to a station on it. A failure is forgotten
     * when the same thing next succeeds.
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
     * What the last thing done to a machine or to a station on it answered, such as the line
     * {@code start} printed.
     *
     * @param machine the machine
     * @return the answer, empty when nothing was done or it failed
     */
    public String lastAnswer(Machine machine) {
        return entry(machine).lastAnswer;
    }

    /**
     * What the last thing done to the fleet answered: what was created, which stations were given the
     * configuration, and so on.
     *
     * @return the answer, empty when nothing was done or it failed
     */
    public String fleetAnswer() {
        return fleetAnswer;
    }

    /**
     * Why the last thing done to the fleet failed, with what was done before it failed; and why
     * the dashboard's list of the fleet's stations cannot be read, when it cannot.
     *
     * @return the failure in full, empty when there is none
     */
    public String fleetFailure() {
        String list = membersFailure;
        String last = fleetFailure;
        return list.isEmpty() ? last : last.isEmpty() ? list : last + "\n" + list;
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
     * The chosen machine: the one chosen itself, or the one the chosen station is on.
     *
     * @return the machine, empty when nothing is chosen
     */
    public Optional<Machine> chosen() {
        synchronized (choice) {
            return Optional.ofNullable(chosenMachine);
        }
    }

    /**
     * The chosen station.
     *
     * @return the station, empty when a machine or nothing is chosen
     */
    public Optional<StationRef> chosenStation() {
        synchronized (choice) {
            return chosenMachine == null || chosenStation == null ? Optional.empty()
                    : Optional.of(new StationRef(chosenMachine, chosenStation));
        }
    }

    /**
     * Chooses a machine and none of its stations: no kouriers are listed, and the machine is read at
     * once.
     *
     * @param machine the machine, or null for nothing
     */
    public void chooseMachine(Machine machine) {
        choose(machine, null);
    }

    /**
     * Chooses a station: its kouriers are listed from now on, and its machine is read at once.
     *
     * @param station the station, or null for nothing
     */
    public void chooseStation(StationRef station) {
        choose(station == null ? null : station.machine(), station == null ? null : station.station());
    }

    private void choose(Machine machine, String station) {
        if (machine != null) {
            entry(machine);
        }
        synchronized (choice) {
            if (Objects.equals(chosenMachine, machine) && Objects.equals(chosenStation, station)) {
                return;
            }
            chosenMachine = machine;
            chosenStation = station;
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
     * The kouriers of the chosen station.
     *
     * @return the kouriers, empty when no station is chosen or it holds none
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
     * Chooses a kourier of the chosen station: its chain is read now, and again whenever its count of
     * commits changes.
     *
     * @param kourier the kourier's UUID, or null for none
     * @return completes when the chain has been read, or at once when there is nothing to read
     */
    public CompletableFuture<Void> chooseKourier(String kourier) {
        Machine machine;
        String station;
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
            machine = chosenMachine;
            station = chosenStation;
        }
        changed();
        if (machine == null || station == null || kourier == null) {
            return CompletableFuture.completedFuture(null);
        }
        Entry entry = entry(machine);
        CompletableFuture<Void> done = new CompletableFuture<>();
        Thread.ofVirtual().name("kourier-chain-" + machine.host()).start(() -> {
            try {
                readChain(entry, station);
            } finally {
                done.complete(null);
                changed();
            }
        });
        return done;
    }

    /**
     * The chain of the chosen kourier, as its station printed it.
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
     * that was unreachable less than {@link #UNREACHABLE_RETRY} ago. The dashboard's list of the
     * fleet's stations is read again as well. It returns at once.
     *
     * @return completes when every reading this call started has ended
     */
    public CompletableFuture<Void> poll() {
        readMembers();
        List<CompletableFuture<Void>> started = new ArrayList<>();
        Instant now = clock.instant();
        for (Entry entry : entries.values()) {
            synchronized (entry.lock) {
                if (entry.inFlight != null) {
                    continue;
                }
            }
            Instant last = entry.lastAttempt;
            if (entry.reading.state() == MachineState.UNREACHABLE && last != null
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

    private CompletableFuture<Void> refreshAll() {
        readMembers();
        List<CompletableFuture<Void>> started = new ArrayList<>();
        for (Machine machine : fleet.machines()) {
            started.add(refresh(machine));
        }
        changed();
        return CompletableFuture.allOf(started.toArray(CompletableFuture[]::new));
    }

    private void readOnce(Entry entry) {
        entry.lastAttempt = clock.instant();
        MachineReading reading = client.read(entry.machine);
        entry.lastAttempt = clock.instant();
        if (reading.state() == MachineState.FAILED && !entry.reading.stations().isEmpty()) {
            // The stations last seen stay listed, as not answering, while the software there fails to answer.
            reading = new MachineReading(entry.machine, MachineState.FAILED, entry.reading.stations(), reading.failure());
        }
        entry.reading = reading;
        fail(entry, Source.READING, reading.failure());
        String station = chosenStationOn(entry.machine);
        if (station == null) {
            return;
        }
        if (reading.state() != MachineState.INSTALLED || reading.station(station).isEmpty()) {
            synchronized (choice) {
                if (isChosen(entry.machine, station)) {
                    kouriers = List.of();
                }
            }
            fail(entry, Source.KOURIERS, null);
            return;
        }
        try {
            List<KourierRow> rows = client.kouriers(entry.machine, station);
            synchronized (choice) {
                if (isChosen(entry.machine, station)) {
                    kouriers = rows;
                }
            }
            fail(entry, Source.KOURIERS, null);
        } catch (StationException e) {
            fail(entry, Source.KOURIERS, e.getMessage());
            return;
        }
        readChain(entry, station);
    }

    private String chosenStationOn(Machine machine) {
        synchronized (choice) {
            return machine.equals(chosenMachine) ? chosenStation : null;
        }
    }

    /** Whether a station is the chosen one; call it holding {@link #choice}. */
    private boolean isChosen(Machine machine, String station) {
        return machine.equals(chosenMachine) && station.equals(chosenStation);
    }

    /** Reads the chosen kourier's chain when it has not been read, or its commits have changed. */
    private void readChain(Entry entry, String station) {
        String kourier;
        int commits = -1;
        synchronized (choice) {
            if (!isChosen(entry.machine, station) || chosenKourier == null) {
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
            String text = client.show(entry.machine, station, kourier);
            synchronized (choice) {
                if (isChosen(entry.machine, station) && kourier.equals(chosenKourier)) {
                    chain = text;
                    chainOf = kourier;
                    chainCommits = commits;
                }
            }
            fail(entry, Source.CHAIN, null);
        } catch (StationException e) {
            fail(entry, Source.CHAIN, e.getMessage());
        }
    }

    private static String plain(String label) {
        return label.replace("…", "");
    }

    /** Marks an action as under way, or says why it cannot be; fleetWords is null unless it changes the fleet. */
    private boolean begin(Entry entry, StationAction action, String station, String fleetWords) {
        synchronized (actions) {
            String busy = fleetUnderWay;
            boolean there = false;
            if (busy == null && entry.underWay != null) {
                busy = entry.underWay.underWay();
                there = true;
            }
            if (busy == null && fleetWords != null) {
                busy = busyElsewhere();
            }
            if (busy != null) {
                fail(entry, Source.ACTION, plain(action.label(entry.reading.state())) + " was not run on "
                        + entry.machine.host() + ": " + busy.toLowerCase(Locale.ROOT) + " is still under way"
                        + (there ? " there." : "."));
                return false;
            }
            entry.underWay = action;
            entry.underWayStation = station;
            entry.lastAnswer = "";
            synchronized (entry.lock) {
                entry.failures.remove(Source.ACTION);
                if (action == StationAction.INSTALL) {
                    entry.installOutput.clear();
                }
            }
            if (fleetWords != null) {
                fleetUnderWay = fleetWords;
                fleetAnswer = "";
                fleetFailure = "";
            }
            return true;
        }
    }

    /** What is being done to some machine, in words; null when nothing is. Call it holding {@link #actions}. */
    private String busyElsewhere() {
        for (Entry other : entries.values()) {
            StationAction action = other.underWay;
            if (action != null) {
                return action.underWay() + " on " + other.machine.host();
            }
        }
        return null;
    }

    private void end(Entry entry, boolean ofFleet) {
        synchronized (actions) {
            entry.underWay = null;
            entry.underWayStation = null;
            if (ofFleet) {
                fleetUnderWay = null;
            }
        }
    }

    /**
     * Does something to a machine, off the caller's thread, then reads the machine again. It is
     * refused, as a failure of the machine, while something else is being done to that machine or
     * to the fleet.
     *
     * @param machine the machine
     * @param action  what to do: {@link StationAction#INSTALL} or {@link StationAction#REFRESH}
     * @return completes with whether it succeeded, once the machine has been read again
     * @throws IllegalArgumentException for an action that acts on a station
     */
    public CompletableFuture<Boolean> perform(Machine machine, StationAction action) {
        Entry entry = entry(machine);
        if (action == StationAction.REFRESH) {
            return refresh(machine).thenApply(nothing -> Boolean.TRUE);
        }
        if (action != StationAction.INSTALL) {
            throw new IllegalArgumentException(action + " acts on a station, not on a machine");
        }
        if (!begin(entry, action, null, null)) {
            changed();
            return CompletableFuture.completedFuture(Boolean.FALSE);
        }
        changed();
        CompletableFuture<Boolean> done = new CompletableFuture<>();
        Thread.ofVirtual().name("kourier-install-" + machine.host()).start(() -> {
            boolean succeeded = false;
            try {
                client.install(machine, line -> installLine(entry, line));
                entry.lastAnswer = "The station software was installed on " + machine.host() + ".";
                succeeded = true;
            } catch (StationException e) {
                fail(entry, Source.ACTION, e.getMessage());
            } catch (RuntimeException e) {
                fail(entry, Source.ACTION, "The install failed on " + machine.host() + ": " + e);
            } finally {
                end(entry, false);
                changed();
                boolean result = succeeded;
                refresh(machine).whenComplete((nothing, failure) -> done.complete(result));
            }
        });
        return done;
    }

    /**
     * Does something to a station, off the caller's thread, then reads its machine again; after an
     * action that changes which stations the fleet has, every machine is read again. It is refused,
     * as a failure of the station's machine, while something else is being done there or to the fleet.
     *
     * <p>{@link StationAction#REMOVE} deletes the station with its keys and kouriers; ask the person
     * before calling.
     *
     * @param station   the station
     * @param action what to do
     * @return completes with whether it succeeded, once what it changed has been read again
     */
    public CompletableFuture<Boolean> perform(StationRef station, StationAction action) {
        Machine machine = station.machine();
        Entry entry = entry(machine);
        if (action.ofMachine()) {
            return perform(machine, action);
        }
        boolean ofFleet = action.ofFleet();
        if (!begin(entry, action, station.station(), ofFleet ? action.underWay() + " " + station.label() : null)) {
            changed();
            return CompletableFuture.completedFuture(Boolean.FALSE);
        }
        changed();
        CompletableFuture<Boolean> done = new CompletableFuture<>();
        Thread.ofVirtual().name("kourier-" + action.name().toLowerCase(Locale.ROOT) + "-" + machine.host())
                .start(() -> {
                    boolean succeeded = false;
                    try {
                        if (ofFleet) {
                            FleetOperations.Outcome outcome = switch (action) {
                                case JOIN -> operations.join(station);
                                case LEAVE -> operations.leave(station);
                                case REMOVE -> operations.removeStation(station);
                                default -> throw new IllegalStateException(action.name());
                            };
                            succeeded = told(outcome);
                        } else {
                            entry.lastAnswer = switch (action) {
                                case START -> client.start(machine, station.station());
                                case STOP -> client.stop(machine, station.station());
                                case LAUNCH_FAILSAFE, LAUNCH_APPROVAL, LAUNCH_INFORMATION, LAUNCH_JUNK,
                                     LAUNCH_CRITICAL -> action.label() + " launched into " + station.label()
                                        + " as kourier "
                                        + client.launchTest(machine, station.station(), action.testAgent().orElseThrow());
                                default -> throw new IllegalStateException(action.name());
                            };
                            succeeded = true;
                        }
                    } catch (StationException e) {
                        fail(entry, Source.ACTION, e.getMessage());
                    } catch (RuntimeException e) {
                        fail(entry, Source.ACTION, plain(action.label()) + " failed on " + machine.host() + ": " + e);
                    } finally {
                        end(entry, ofFleet);
                        changed();
                        boolean result = succeeded;
                        (ofFleet ? refreshAll() : refresh(machine))
                                .whenComplete((nothing, failure) -> done.complete(result));
                    }
                });
        return done;
    }

    /** Keeps what an operation on the fleet answered, as its answer or as its failure. */
    private boolean told(FleetOperations.Outcome outcome) {
        if (outcome.succeeded()) {
            fleetAnswer = outcome.words();
            fleetFailure = "";
        } else {
            fleetAnswer = "";
            fleetFailure = outcome.words();
        }
        return outcome.succeeded();
    }

    /**
     * Creates the test fleet on this Mac, off the caller's thread, then reads every machine again:
     * two stations that between them play every role, added to the fleet, given the fleet's
     * configuration and started. See {@link FleetOperations#createTestFleet()}.
     *
     * @return completes with whether it succeeded, once every machine has been read again
     */
    public CompletableFuture<Boolean> createTestFleet() {
        return ofFleet(FleetAction.CREATE_TEST_FLEET, operations::createTestFleet);
    }

    /**
     * Creates a station on a machine, adds it to the fleet, gives the fleet its configuration and
     * starts the station, off the caller's thread, then reads every machine again. See
     * {@link FleetOperations#addStation(Machine, String, Collection)}.
     *
     * @param machine the machine
     * @param name    the new station's name
     * @param roles   the roles its services play, one or more
     * @return completes with whether it succeeded, once every machine has been read again
     */
    public CompletableFuture<Boolean> addStation(Machine machine, String name, Collection<ServiceKind> roles) {
        entry(machine);
        List<ServiceKind> played = List.copyOf(roles);
        return ofFleet(FleetAction.ADD_STATION, () -> operations.addStation(machine, name, played));
    }

    /**
     * Gives every station of the fleet the fleet's configuration, off the caller's thread, then reads
     * every machine again.
     *
     * @return completes with whether every station was given it, once every machine has been read again
     */
    public CompletableFuture<Boolean> applyConfiguration() {
        return ofFleet(FleetAction.APPLY, operations::apply);
    }

    /**
     * Updates the station software of every machine that has it and restarts the stations that were
     * running, off the caller's thread, then reads every machine again. What each install prints
     * is kept with its machine. See {@link FleetOperations#updateFleet(java.util.function.BiConsumer)}.
     *
     * @return completes with whether every machine was updated, once every machine has been read again
     */
    public CompletableFuture<Boolean> updateFleet() {
        return ofFleet(FleetAction.UPDATE_FLEET,
                () -> operations.updateFleet((machine, line) -> installLine(entry(machine), line)));
    }

    private CompletableFuture<Boolean> ofFleet(FleetAction action, Supplier<FleetOperations.Outcome> work) {
        synchronized (actions) {
            String busy = fleetUnderWay != null ? fleetUnderWay : busyElsewhere();
            if (busy != null) {
                fleetAnswer = "";
                fleetFailure = plain(action.label()) + " was not started: " + busy.toLowerCase(Locale.ROOT)
                        + " is still under way.";
                changed();
                return CompletableFuture.completedFuture(Boolean.FALSE);
            }
            fleetUnderWay = action.underWay();
            fleetAnswer = "";
            fleetFailure = "";
        }
        changed();
        CompletableFuture<Boolean> done = new CompletableFuture<>();
        Thread.ofVirtual().name("kourier-fleet-" + action.name().toLowerCase(Locale.ROOT)).start(() -> {
            boolean succeeded = false;
            try {
                succeeded = told(work.get());
            } catch (RuntimeException e) {
                fleetFailure = plain(action.label()) + " failed: " + e;
            } finally {
                synchronized (actions) {
                    fleetUnderWay = null;
                }
                boolean result = succeeded;
                refreshAll().whenComplete((nothing, failure) -> done.complete(result));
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
