package network.ike.kourier.dashboard;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiConsumer;

/**
 * What changes which nodes the fleet has, each done from start to end on the caller's thread: the
 * window runs them off the JavaFX thread and the headless command runs them as they are. Each
 * answers what it did in plain words, and a step that fails ends it there, with what was done
 * before it told as well.
 */
public final class FleetOperations {

    /** The first node of the test fleet: it takes mail in and scores it. */
    public static final String TEST_1 = "test-1";

    /** The second node of the test fleet: it decides where a kourier goes and puts it before a person. */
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
    private final NodeClient client;
    private final FleetMembers members;
    private final FleetConfigurator configurator;

    /**
     * Creates the operations of a fleet.
     *
     * @param fleet   the machines
     * @param client  asks their nodes
     * @param members which nodes the fleet has
     */
    public FleetOperations(Fleet fleet, NodeClient client, FleetMembers members) {
        this.fleet = Objects.requireNonNull(fleet, "fleet");
        this.client = Objects.requireNonNull(client, "client");
        this.members = Objects.requireNonNull(members, "members");
        this.configurator = new FleetConfigurator(fleet, client, members);
    }

    /**
     * Creates the test fleet on this Mac: node {@value #TEST_1} with the mail adapter and scoring
     * stations and node {@value #TEST_2} with the kernel and curator stations, both added to the
     * fleet, given the fleet's configuration and started. A node of either name that exists is
     * used as it is.
     *
     * @return what was done
     */
    public Outcome createTestFleet() {
        Machine local = fleet.local();
        NodeRef first = new NodeRef(local, TEST_1);
        NodeRef second = new NodeRef(local, TEST_2);
        List<String> lines = new ArrayList<>();
        try {
            lines.add(client.create(local, TEST_1, List.of(NodeRole.MAIL_ADAPTER, NodeRole.SCORING)));
            lines.add(client.create(local, TEST_2, List.of(NodeRole.KERNEL, NodeRole.CURATOR)));
            members.add(first);
            members.add(second);
            FleetConfigurator.Applied applied = configurator.apply();
            lines.add(applied.summary());
            lines.add(client.start(local, TEST_1));
            lines.add(client.start(local, TEST_2));
            return outcome(applied.gave(first) && applied.gave(second), lines);
        } catch (NodeException e) {
            return failed(lines, e);
        }
    }

    /**
     * Creates a node on a machine, adds it to the fleet, gives the whole fleet its configuration
     * and starts the new node. It is refused when the name is not one a node may have, no role is
     * given, or the machine already has a node of that name.
     *
     * @param machine the machine, which must answer and have the node software
     * @param name    the new node's name
     * @param roles   the roles its stations play, one or more
     * @return what was done
     */
    public Outcome addNode(Machine machine, String name, Collection<NodeRole> roles) {
        List<String> lines = new ArrayList<>();
        try {
            String problem = NodeClient.nameProblem(name);
            if (problem != null) {
                throw new NodeException(NodeException.Kind.REFUSED, "Refused: " + problem + " Nothing was run.");
            }
            if (roles == null || roles.isEmpty()) {
                throw new NodeException(NodeException.Kind.REFUSED,
                        "Refused: a node's stations play one role or more. Nothing was run.");
            }
            if (client.nodes(machine).stream().anyMatch(status -> name.equals(status.node()))) {
                throw new NodeException(NodeException.Kind.REFUSED, "Refused: " + machine.host()
                        + " already has a node called " + name + ". Nothing was changed.");
            }
            NodeRef node = new NodeRef(machine, name);
            lines.add(client.create(machine, name, roles));
            members.add(node);
            FleetConfigurator.Applied applied = configurator.apply();
            lines.add(applied.summary());
            lines.add(client.start(machine, name));
            return outcome(applied.gave(node), lines);
        } catch (NodeException e) {
            return failed(lines, e);
        }
    }

    /**
     * Adds a node that exists to the fleet and gives the whole fleet its configuration.
     *
     * @param node the node
     * @return what was done
     */
    public Outcome join(NodeRef node) {
        List<String> lines = new ArrayList<>();
        try {
            existing(node);
            lines.add(members.add(node) ? "Node " + node.label() + " was added to the fleet."
                    : "Node " + node.label() + " was in the fleet already.");
            FleetConfigurator.Applied applied = configurator.apply();
            lines.add(applied.summary());
            return outcome(applied.gave(node), lines);
        } catch (NodeException e) {
            return failed(lines, e);
        }
    }

    /**
     * Takes a node out of the fleet and gives the rest their configuration. The node itself is not
     * deleted, stopped or asked anything.
     *
     * @param node the node
     * @return what was done
     */
    public Outcome leave(NodeRef node) {
        List<String> lines = new ArrayList<>();
        try {
            if (!members.remove(node)) {
                throw new NodeException(NodeException.Kind.REFUSED,
                        "Node " + node.label() + " is not in the fleet. Nothing was changed.");
            }
            lines.add("Node " + node.label() + " was taken out of the fleet. It was not deleted.");
            FleetConfigurator.Applied applied = configurator.apply();
            lines.add(applied.summary());
            return outcome(applied.complete(), lines);
        } catch (NodeException e) {
            return failed(lines, e);
        }
    }

    /**
     * Deletes a node with its keys and kouriers, which cannot be recovered: stops it when it is
     * running, removes it, takes it out of the fleet and gives the rest their configuration. Ask
     * the person first; this does not.
     *
     * @param node the node
     * @return what was done
     */
    public Outcome removeNode(NodeRef node) {
        List<String> lines = new ArrayList<>();
        try {
            NodeStatus status = existing(node);
            if (status.running()) {
                lines.add(client.stop(node.machine(), node.node()));
            }
            lines.add(client.remove(node.machine(), node.node()));
            if (!members.remove(node)) {
                return outcome(true, lines);
            }
            FleetConfigurator.Applied applied = configurator.apply();
            lines.add(applied.summary());
            return outcome(applied.complete(), lines);
        } catch (NodeException e) {
            return failed(lines, e);
        }
    }

    /**
     * Updates the node software of every machine that has it, one machine at a time: reinstalls
     * it from the source synced to that machine, then stops and starts each node that was running
     * there, so that it runs the new software. A node that was stopped stays stopped. A machine
     * without the node software is passed over; one that cannot be reached, or whose install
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
            List<NodeStatus> nodes;
            try {
                nodes = client.nodes(machine);
            } catch (NodeException e) {
                if (e.kind() == NodeException.Kind.NOT_INSTALLED) {
                    words.add(host + ": has no node software, so there is nothing to update.");
                } else {
                    words.add(host + ": not updated. " + e.getMessage());
                    all = false;
                }
                continue;
            }
            List<String> running = new ArrayList<>();
            for (NodeStatus status : nodes) {
                if (status.running() && status.node() != null) {
                    running.add(status.node());
                }
            }
            try {
                client.install(machine, lines == null ? null : line -> lines.accept(machine, line));
            } catch (NodeException e) {
                words.add(host + ": not updated; the install failed. " + e.getMessage());
                all = false;
                continue;
            }
            updated++;
            List<String> restarted = new ArrayList<>();
            for (String node : running) {
                try {
                    client.stop(machine, node);
                    client.start(machine, node);
                    restarted.add(node);
                } catch (NodeException e) {
                    words.add(host + ": node " + node + " was not restarted. " + e.getMessage());
                    all = false;
                }
            }
            words.add(host + ": the node software was reinstalled"
                    + (restarted.isEmpty() ? "; no node was running, so none was restarted."
                    : "; restarted " + String.join(", ", restarted) + "."));
        }
        if (updated == 0 && all) {
            words.add("No machine of the fleet has the node software.");
        }
        return outcome(all, words);
    }

    /**
     * Gives every node of the fleet the fleet's configuration.
     *
     * @return which nodes were given it, and which were not and why
     */
    public Outcome apply() {
        try {
            FleetConfigurator.Applied applied = configurator.apply();
            return new Outcome(applied.complete(), applied.summary());
        } catch (NodeException e) {
            return failed(new ArrayList<>(), e);
        }
    }

    private NodeStatus existing(NodeRef node) throws NodeException {
        String problem = NodeClient.nameProblem(node.node());
        if (problem != null) {
            throw new NodeException(NodeException.Kind.REFUSED, "Refused: " + problem + " Nothing was run.");
        }
        Optional<NodeStatus> found = client.nodes(node.machine()).stream()
                .filter(status -> node.node().equals(status.node())).findFirst();
        if (found.isEmpty()) {
            throw new NodeException(NodeException.Kind.REFUSED, node.machine().host() + " has no node called "
                    + node.node() + ". Nothing was changed.");
        }
        return found.get();
    }

    private static Outcome outcome(boolean succeeded, List<String> lines) {
        return new Outcome(succeeded, String.join("\n", lines));
    }

    private static Outcome failed(List<String> lines, NodeException e) {
        List<String> all = new ArrayList<>(lines);
        all.add(e.getMessage());
        return outcome(false, all);
    }
}
