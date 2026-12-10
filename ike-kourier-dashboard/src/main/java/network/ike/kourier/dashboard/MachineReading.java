package network.ike.kourier.dashboard;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * What one reading of a machine found: its state, the status of each node on it when the node
 * software answered, and the failure in plain words when the reading failed.
 *
 * @param machine the machine
 * @param state   the machine's state
 * @param nodes   the status of each node on the machine, in the software's order; empty unless it
 *                answered, or answered before and now fails to
 * @param failure why the reading failed, in plain words; null when it did not
 */
public record MachineReading(Machine machine, MachineState state, List<NodeStatus> nodes, String failure) {

    /**
     * Checks the machine and state and keeps the list unchangeable.
     *
     * @param machine the machine
     * @param state   the machine's state
     * @param nodes   the status of each node, or null for none
     * @param failure the failure, or null
     */
    public MachineReading {
        Objects.requireNonNull(machine, "machine");
        Objects.requireNonNull(state, "state");
        nodes = nodes == null ? List.of() : List.copyOf(nodes);
    }

    /**
     * A machine that has not been read yet.
     *
     * @param machine the machine
     * @return the reading
     */
    public static MachineReading checking(Machine machine) {
        return new MachineReading(machine, MachineState.CHECKING, List.of(), null);
    }

    /**
     * The status of one node on the machine.
     *
     * @param node the node's name
     * @return the status, empty when the machine has no node of that name
     */
    public Optional<NodeStatus> node(String node) {
        return nodes.stream().filter(status -> node.equals(status.node())).findFirst();
    }

    /**
     * The version of the node software, as the machine's nodes report it.
     *
     * @return the version, empty when no node said
     */
    public String version() {
        return nodes.stream().map(NodeStatus::version).filter(version -> version != null && !version.isBlank())
                .findFirst().orElse("");
    }
}
