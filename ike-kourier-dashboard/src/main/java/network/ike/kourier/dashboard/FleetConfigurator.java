package network.ike.kourier.dashboard;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Gives every node of the fleet the fleet's configuration: it reads the card of each node the
 * fleet has, writes into each the host by which the other machines reach that node's machine,
 * puts the cards together as {@code {"nodes":[...]}}, and gives that document to every node whose
 * card could be read, on the standard input of its {@code apply-fleet} command.
 *
 * <p>A node whose machine cannot be reached, or whose card cannot be read, is left out of the
 * document and named in the result; the others are still given the configuration. Machines are
 * asked at the same time, so a slow one delays no other; the nodes of one machine are asked one
 * after another.
 */
public final class FleetConfigurator {

    /**
     * A node of the fleet that was not given the configuration.
     *
     * @param member the node, as a person reads it
     * @param why    why not, in plain words
     */
    public record Skipped(String member, String why) {
    }

    /**
     * What giving out the configuration did.
     *
     * @param nodes    how many nodes the configuration describes
     * @param given    the nodes that were given the configuration
     * @param skipped  the nodes of the fleet that were not, each with why
     * @param document the configuration that was given, as JSON; empty when no card could be read
     */
    public record Applied(int nodes, List<NodeRef> given, List<Skipped> skipped, String document) {

        /**
         * Keeps the lists unchangeable.
         *
         * @param nodes    how many nodes the configuration describes
         * @param given    the nodes that were given the configuration
         * @param skipped  the nodes that were not
         * @param document the configuration that was given
         */
        public Applied {
            given = List.copyOf(given);
            skipped = List.copyOf(skipped);
        }

        /**
         * Whether every node of the fleet was given the configuration.
         *
         * @return whether none was left out
         */
        public boolean complete() {
            return skipped.isEmpty();
        }

        /**
         * Whether one node was given the configuration.
         *
         * @param node the node
         * @return whether it is among those given
         */
        public boolean gave(NodeRef node) {
            return given.contains(node);
        }

        /**
         * What happened, for a person to read.
         *
         * @return how many nodes were given the configuration, and which were not and why
         */
        public String summary() {
            List<String> lines = new ArrayList<>();
            if (given.isEmpty() && skipped.isEmpty()) {
                lines.add("The fleet has no nodes, so there is no configuration to give.");
            } else if (given.isEmpty()) {
                lines.add("No node was given the fleet's configuration.");
            } else {
                List<String> names = new ArrayList<>();
                for (NodeRef node : given) {
                    names.add(node.label());
                }
                lines.add("The configuration of a fleet of " + count(nodes) + " was given to " + count(given.size())
                        + ": " + String.join(", ", names) + ".");
            }
            for (Skipped one : skipped) {
                lines.add("Not given to " + one.member() + ": " + one.why());
            }
            return String.join("\n", lines);
        }

        private static String count(int nodes) {
            return nodes == 1 ? "1 node" : nodes + " nodes";
        }
    }

    /** One node of the fleet while the configuration is put together. */
    private static final class Slot {
        private final FleetMembers.Member member;
        private NodeRef node;
        private ObjectNode card;
        private String why;
        private boolean given;

        private Slot(FleetMembers.Member member) {
            this.member = member;
        }
    }

    private final Fleet fleet;
    private final NodeClient client;
    private final FleetMembers members;

    /**
     * Creates the configurator of a fleet.
     *
     * @param fleet   the machines
     * @param client  asks their nodes
     * @param members which nodes the fleet has
     */
    public FleetConfigurator(Fleet fleet, NodeClient client, FleetMembers members) {
        this.fleet = Objects.requireNonNull(fleet, "fleet");
        this.client = Objects.requireNonNull(client, "client");
        this.members = Objects.requireNonNull(members, "members");
    }

    /**
     * Gives every node of the fleet the fleet's configuration.
     *
     * @return which nodes were given it, and which were not and why
     * @throws NodeException if the list of the fleet's nodes cannot be read
     */
    public Applied apply() throws NodeException {
        List<Slot> slots = new ArrayList<>();
        Map<Machine, List<Slot>> byMachine = new LinkedHashMap<>();
        for (FleetMembers.Member member : members.read()) {
            Slot slot = new Slot(member);
            slots.add(slot);
            Machine machine = fleet.find(member.host()).orElse(null);
            if (machine == null) {
                slot.why = member.host() + " is not one of the fleet's machines.";
                continue;
            }
            slot.node = new NodeRef(machine, member.node());
            byMachine.computeIfAbsent(machine, key -> new ArrayList<>()).add(slot);
        }
        eachMachine(byMachine, this::readCards);
        ArrayNode cards = Json.array();
        int described = 0;
        for (Slot slot : slots) {
            if (slot.card != null) {
                cards.add(slot.card);
                described++;
            }
        }
        String document = "";
        if (described > 0) {
            ObjectNode root = Json.object();
            root.set("nodes", cards);
            document = Json.write(root);
            String configuration = document;
            eachMachine(byMachine, machineSlots -> give(machineSlots, configuration));
        }
        List<NodeRef> given = new ArrayList<>();
        List<Skipped> skipped = new ArrayList<>();
        for (Slot slot : slots) {
            if (slot.given) {
                given.add(slot.node);
            } else {
                skipped.add(new Skipped(slot.member.label(), slot.why));
            }
        }
        return new Applied(described, given, skipped, document);
    }

    /** Does the same to the nodes of every machine, all machines at once, and waits for all. */
    private static void eachMachine(Map<Machine, List<Slot>> byMachine, Consumer<List<Slot>> work) {
        List<CompletableFuture<Void>> running = new ArrayList<>();
        for (Map.Entry<Machine, List<Slot>> entry : byMachine.entrySet()) {
            CompletableFuture<Void> done = new CompletableFuture<>();
            running.add(done);
            Thread.ofVirtual().name("kourier-configuration-" + entry.getKey().host()).start(() -> {
                try {
                    work.accept(entry.getValue());
                } catch (RuntimeException e) {
                    for (Slot slot : entry.getValue()) {
                        if (slot.why == null && !slot.given) {
                            slot.why = e.toString();
                        }
                    }
                } finally {
                    done.complete(null);
                }
            });
        }
        CompletableFuture.allOf(running.toArray(CompletableFuture[]::new)).join();
    }

    private void readCards(List<Slot> slots) {
        String unreachable = null;
        for (Slot slot : slots) {
            if (unreachable != null) {
                slot.why = unreachable;
                continue;
            }
            try {
                JsonNode card = Json.parse(client.card(slot.node.machine(), slot.node.node()),
                        "the card of node " + slot.node.label());
                if (!(card instanceof ObjectNode object)) {
                    slot.why = "Could not read the card of node " + slot.node.label() + ": it is not a JSON object.";
                    continue;
                }
                object.put("host", fleet.hostForOthers(slot.node.machine()));
                slot.card = object;
            } catch (NodeException e) {
                slot.why = e.getMessage();
                if (e.kind() == NodeException.Kind.UNREACHABLE || e.kind() == NodeException.Kind.NOT_INSTALLED) {
                    unreachable = e.getMessage();
                }
            }
        }
    }

    private void give(List<Slot> slots, String configuration) {
        for (Slot slot : slots) {
            if (slot.card == null) {
                continue;
            }
            try {
                client.applyFleet(slot.node.machine(), slot.node.node(), configuration);
                slot.given = true;
            } catch (NodeException e) {
                slot.why = e.getMessage();
            }
        }
    }
}
