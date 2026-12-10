package network.ike.kourier.dashboard;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiConsumer;

/**
 * What changes which stations the fleet has, each done from start to end on the caller's thread: the
 * window runs them off the JavaFX thread and the headless command runs them as they are. Each
 * answers what it did in plain words, and a step that fails ends it there, with what was done
 * before it told as well.
 */
public final class FleetOperations {

    /** The first station of the test fleet: it takes mail in and scores it. */
    public static final String TEST_1 = "test-1";

    /** The second station of the test fleet: it decides where a kourier goes and puts it before a person. */
    public static final String TEST_2 = "test-2";

    /**
     * How one operation ended.
     *
     * @param succeeded whether everything asked was done
     * @param words     what was done, and what was not and why, one fact on each line
     */
    public record Outcome(boolean succeeded, String words) {
    }

    private final Fleet fleet;
    private final StationClient client;
    private final FleetMembers members;
    private final FleetConfigurator configurator;

    /**
     * Creates the operations of a fleet.
     *
     * @param fleet   the machines
     * @param client  asks their stations
     * @param members which stations the fleet has
     */
    public FleetOperations(Fleet fleet, StationClient client, FleetMembers members) {
        this.fleet = Objects.requireNonNull(fleet, "fleet");
        this.client = Objects.requireNonNull(client, "client");
        this.members = Objects.requireNonNull(members, "members");
        this.configurator = new FleetConfigurator(fleet, client, members);
    }

    /**
     * Creates the test fleet on this Mac: station {@value #TEST_1} with the mail adapter and scoring
     * services and station {@value #TEST_2} with the kernel and curator services, both added to the
     * fleet, given the fleet's configuration and started. A station of either name that exists is
     * used as it is.
     *
     * @return what was done
     */
    public Outcome createTestFleet() {
        Machine local = fleet.local();
        StationRef first = new StationRef(local, TEST_1);
        StationRef second = new StationRef(local, TEST_2);
        List<String> lines = new ArrayList<>();
        try {
            lines.add(client.create(local, TEST_1, List.of(ServiceKind.MAIL_ADAPTER, ServiceKind.SCORING)));
            lines.add(client.create(local, TEST_2, List.of(ServiceKind.KERNEL, ServiceKind.CURATOR)));
            members.add(first);
            members.add(second);
            FleetConfigurator.Applied applied = configurator.apply();
            lines.add(applied.summary());
            lines.add(client.start(local, TEST_1));
            lines.add(client.start(local, TEST_2));
            return outcome(applied.gave(first) && applied.gave(second), lines);
        } catch (StationException e) {
            return failed(lines, e);
        }
    }

    /**
     * Creates a station on a machine, adds it to the fleet, gives the whole fleet its configuration
     * and starts the new station. It is refused when the name is not one a station may have, no role is
     * given, or the machine already has a station of that name.
     *
     * @param machine the machine, which must answer and have the station software
     * @param name    the new station's name
     * @param roles   the roles its services play, one or more
     * @return what was done
     */
    public Outcome addStation(Machine machine, String name, Collection<ServiceKind> roles) {
        List<String> lines = new ArrayList<>();
        try {
            String problem = StationClient.nameProblem(name);
            if (problem != null) {
                throw new StationException(StationException.Kind.REFUSED, "Refused: " + problem + " Nothing was run.");
            }
            if (roles == null || roles.isEmpty()) {
                throw new StationException(StationException.Kind.REFUSED,
                        "Refused: a station's services play one role or more. Nothing was run.");
            }
            if (client.stations(machine).stream().anyMatch(status -> name.equals(status.station()))) {
                throw new StationException(StationException.Kind.REFUSED, "Refused: " + machine.host()
                        + " already has a station called " + name + ". Nothing was changed.");
            }
            StationRef station = new StationRef(machine, name);
            lines.add(client.create(machine, name, roles));
            members.add(station);
            FleetConfigurator.Applied applied = configurator.apply();
            lines.add(applied.summary());
            lines.add(client.start(machine, name));
            return outcome(applied.gave(station), lines);
        } catch (StationException e) {
            return failed(lines, e);
        }
    }

    /**
     * Adds a station that exists to the fleet and gives the whole fleet its configuration.
     *
     * @param station the station
     * @return what was done
     */
    public Outcome join(StationRef station) {
        List<String> lines = new ArrayList<>();
        try {
            existing(station);
            lines.add(members.add(station) ? "Station " + station.label() + " was added to the fleet."
                    : "Station " + station.label() + " was in the fleet already.");
            FleetConfigurator.Applied applied = configurator.apply();
            lines.add(applied.summary());
            return outcome(applied.gave(station), lines);
        } catch (StationException e) {
            return failed(lines, e);
        }
    }

    /**
     * Takes a station out of the fleet and gives the rest their configuration. The station itself is not
     * deleted, stopped or asked anything.
     *
     * @param station the station
     * @return what was done
     */
    public Outcome leave(StationRef station) {
        List<String> lines = new ArrayList<>();
        try {
            if (!members.remove(station)) {
                throw new StationException(StationException.Kind.REFUSED,
                        "Station " + station.label() + " is not in the fleet. Nothing was changed.");
            }
            lines.add("Station " + station.label() + " was taken out of the fleet. It was not deleted.");
            FleetConfigurator.Applied applied = configurator.apply();
            lines.add(applied.summary());
            return outcome(applied.complete(), lines);
        } catch (StationException e) {
            return failed(lines, e);
        }
    }

    /**
     * Deletes a station with its keys and kouriers, which cannot be recovered: stops it when it is
     * running, removes it, takes it out of the fleet and gives the rest their configuration. Ask
     * the person first; this does not.
     *
     * @param station the station
     * @return what was done
     */
    public Outcome removeStation(StationRef station) {
        List<String> lines = new ArrayList<>();
        try {
            StationStatus status = existing(station);
            if (status.running()) {
                lines.add(client.stop(station.machine(), station.station()));
            }
            lines.add(client.remove(station.machine(), station.station()));
            if (!members.remove(station)) {
                return outcome(true, lines);
            }
            FleetConfigurator.Applied applied = configurator.apply();
            lines.add(applied.summary());
            return outcome(applied.complete(), lines);
        } catch (StationException e) {
            return failed(lines, e);
        }
    }

    /**
     * Updates the station software of every machine that has it, one machine at a time: reinstalls
     * it from the source synced to that machine, then stops and starts each station that was running
     * there, so that it runs the new software. A station that was stopped stays stopped. A machine
     * without the station software is passed over; one that cannot be reached, or whose install
     * fails, is named and the others are still updated.
     *
     * @param lines told each line the install prints, with the machine it came from; may be null
     * @return what was done on each machine, succeeded when every machine that could have been
     *         updated was
     */
    public Outcome updateFleet(BiConsumer<Machine, String> lines) {
        List<String> words = new ArrayList<>();
        boolean all = true;
        int updated = 0;
        for (Machine machine : fleet.machines()) {
            String host = machine.host();
            List<StationStatus> stations;
            try {
                stations = client.stations(machine);
            } catch (StationException e) {
                if (e.kind() == StationException.Kind.NOT_INSTALLED) {
                    words.add(host + ": has no station software, so there is nothing to update.");
                } else {
                    words.add(host + ": not updated. " + e.getMessage());
                    all = false;
                }
                continue;
            }
            List<String> running = new ArrayList<>();
            for (StationStatus status : stations) {
                if (status.running() && status.station() != null) {
                    running.add(status.station());
                }
            }
            try {
                client.install(machine, lines == null ? null : line -> lines.accept(machine, line));
            } catch (StationException e) {
                words.add(host + ": not updated; the install failed. " + e.getMessage());
                all = false;
                continue;
            }
            updated++;
            List<String> restarted = new ArrayList<>();
            for (String station : running) {
                try {
                    client.stop(machine, station);
                    client.start(machine, station);
                    restarted.add(station);
                } catch (StationException e) {
                    words.add(host + ": station " + station + " was not restarted. " + e.getMessage());
                    all = false;
                }
            }
            words.add(host + ": the station software was reinstalled"
                    + (restarted.isEmpty() ? "; no station was running, so none was restarted."
                    : "; restarted " + String.join(", ", restarted) + "."));
        }
        if (updated == 0 && all) {
            words.add("No machine of the fleet has the station software.");
        }
        return outcome(all, words);
    }

    /**
     * Gives every station of the fleet the fleet's configuration.
     *
     * @return which stations were given it, and which were not and why
     */
    public Outcome apply() {
        try {
            FleetConfigurator.Applied applied = configurator.apply();
            return new Outcome(applied.complete(), applied.summary());
        } catch (StationException e) {
            return failed(new ArrayList<>(), e);
        }
    }

    private StationStatus existing(StationRef station) throws StationException {
        String problem = StationClient.nameProblem(station.station());
        if (problem != null) {
            throw new StationException(StationException.Kind.REFUSED, "Refused: " + problem + " Nothing was run.");
        }
        Optional<StationStatus> found = client.stations(station.machine()).stream()
                .filter(status -> station.station().equals(status.station())).findFirst();
        if (found.isEmpty()) {
            throw new StationException(StationException.Kind.REFUSED, station.machine().host() + " has no station called "
                    + station.station() + ". Nothing was changed.");
        }
        return found.get();
    }

    private static Outcome outcome(boolean succeeded, List<String> lines) {
        return new Outcome(succeeded, String.join("\n", lines));
    }

    private static Outcome failed(List<String> lines, StationException e) {
        List<String> all = new ArrayList<>(lines);
        all.add(e.getMessage());
        return outcome(false, all);
    }
}
