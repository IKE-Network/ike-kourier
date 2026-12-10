package network.ike.kourier.dashboard;

import java.util.Objects;
import java.util.Optional;

/**
 * What one reading of a machine found: the state of its node, the node's status when the node
 * answered, and the failure in plain words when the reading failed.
 *
 * @param machine the machine
 * @param state   the state of its node
 * @param status  the node's status; null unless the node answered
 * @param failure why the reading failed, in plain words; null when it did not
 */
public record MachineReading(Machine machine, NodeState state, NodeStatus status, String failure) {

    /**
     * Checks the machine and state.
     *
     * @param machine the machine
     * @param state   the state of its node
     * @param status  the node's status, or null
     * @param failure the failure, or null
     */
    public MachineReading {
        Objects.requireNonNull(machine, "machine");
        Objects.requireNonNull(state, "state");
    }

    /**
     * A machine that has not been read yet.
     *
     * @param machine the machine
     * @return the reading
     */
    public static MachineReading checking(Machine machine) {
        return new MachineReading(machine, NodeState.CHECKING, null, null);
    }

    /**
     * The node's status, when the node answered.
     *
     * @return the status
     */
    public Optional<NodeStatus> answered() {
        return Optional.ofNullable(status);
    }
}
