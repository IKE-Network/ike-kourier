package network.ike.kourier.dashboard;

import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * What a person fills in to add a station: the machine, the station's name and the roles its services
 * play; and whether, as filled in, it can be done. It knows nothing of JavaFX, so the dialog that
 * shows it only passes on what is typed and ticked.
 */
public final class AddStationForm {

    /**
     * A station to add.
     *
     * @param machine the machine it is created on
     * @param name    its name
     * @param roles   the roles its services play, one or more
     */
    public record Request(Machine machine, String name, Set<ServiceKind> roles) {

        /**
         * Keeps the roles unchangeable.
         *
         * @param machine the machine
         * @param name    the name
         * @param roles   the roles
         */
        public Request {
            Objects.requireNonNull(machine, "machine");
            Objects.requireNonNull(name, "name");
            roles = Set.copyOf(roles);
        }
    }

    private final List<Machine> machines;
    private final Function<Machine, Set<String>> existing;
    private final Set<ServiceKind> roles = EnumSet.noneOf(ServiceKind.class);
    private Machine machine;
    private String name = "";

    /**
     * Creates an empty form.
     *
     * @param machines  the machines a station can be added to
     * @param preferred the machine chosen to begin with; the first of the machines when it is null
     *                  or not among them
     * @param existing  answers the names of the stations a machine already has
     */
    public AddStationForm(List<Machine> machines, Machine preferred, Function<Machine, Set<String>> existing) {
        this.machines = List.copyOf(machines);
        this.existing = Objects.requireNonNull(existing, "existing");
        this.machine = this.machines.contains(preferred) ? preferred
                : this.machines.isEmpty() ? null : this.machines.getFirst();
    }

    /**
     * The machines a station can be added to.
     *
     * @return the machines
     */
    public List<Machine> machines() {
        return machines;
    }

    /**
     * The chosen machine.
     *
     * @return the machine, null when none is chosen
     */
    public Machine machine() {
        return machine;
    }

    /**
     * Chooses the machine.
     *
     * @param machine the machine, or null for none
     */
    public void machine(Machine machine) {
        this.machine = machine;
    }

    /**
     * The name typed so far.
     *
     * @return the name, never null
     */
    public String name() {
        return name;
    }

    /**
     * Sets the name as typed.
     *
     * @param name the name; null reads as empty
     */
    public void name(String name) {
        this.name = name == null ? "" : name.strip();
    }

    /**
     * The roles ticked so far.
     *
     * @return the roles
     */
    public Set<ServiceKind> roles() {
        return Set.copyOf(roles);
    }

    /**
     * Ticks or clears a role.
     *
     * @param role   the role
     * @param played whether the new station's services play it
     */
    public void role(ServiceKind role, boolean played) {
        if (played) {
            roles.add(role);
        } else {
            roles.remove(role);
        }
    }

    /**
     * Why the station cannot be added as the form stands.
     *
     * @return the reason in plain words, empty when it can be added
     */
    public Optional<String> problem() {
        if (machine == null || !machines.contains(machine)) {
            return Optional.of("Choose a machine.");
        }
        if (name.isEmpty()) {
            return Optional.of("Give the station a name.");
        }
        String nameProblem = StationClient.nameProblem(name);
        if (nameProblem != null) {
            return Optional.of(nameProblem);
        }
        if (existing.apply(machine).contains(name)) {
            return Optional.of(machine.host() + " already has a station called " + name + ".");
        }
        if (roles.isEmpty()) {
            return Optional.of("Tick at least one role.");
        }
        return Optional.empty();
    }

    /**
     * Whether the station can be added as the form stands.
     *
     * @return whether nothing is missing or wrong
     */
    public boolean valid() {
        return problem().isEmpty();
    }

    /**
     * The station to add.
     *
     * @return the request
     * @throws IllegalStateException when the form is not {@link #valid()}
     */
    public Request request() {
        Optional<String> problem = problem();
        if (problem.isPresent()) {
            throw new IllegalStateException(problem.get());
        }
        return new Request(machine, name, roles);
    }
}
