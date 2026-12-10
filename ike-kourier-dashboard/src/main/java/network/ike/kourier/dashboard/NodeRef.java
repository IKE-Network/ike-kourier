package network.ike.kourier.dashboard;

import java.util.Objects;

/**
 * One node of the fleet: the machine it is on and its name there.
 *
 * @param machine the machine
 * @param node    the node's name on that machine, such as {@code test-1}
 */
public record NodeRef(Machine machine, String node) {

    /**
     * Checks that nothing is missing.
     *
     * @param machine the machine
     * @param node    the node's name
     */
    public NodeRef {
        Objects.requireNonNull(machine, "machine");
        Objects.requireNonNull(node, "node");
    }

    /**
     * The node as a person reads it.
     *
     * @return such as "test-1 on kec-studio.local"
     */
    public String label() {
        return node + " on " + machine.host();
    }
}
