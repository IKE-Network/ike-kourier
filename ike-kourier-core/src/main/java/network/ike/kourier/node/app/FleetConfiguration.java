package network.ike.kourier.node.app;

import network.ike.kourier.KourierException;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.StationKey;
import network.ike.kourier.node.app.NodeSettings.Role;
import network.ike.kourier.registry.RegistryFileWriter;
import network.ike.kourier.registry.StationDeclaration;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The configuration of a fleet: the card of every node in it. Each node of the fleet is given
 * the same configuration and writes its own registry file from it, so every node trusts the
 * same stations and knows where each takes deliveries.
 *
 * <p>The configuration holds public keys only. A node on the same machine as the node that
 * reads the configuration is reached at its delivery folder; a node on another machine is
 * reached over scp at its card's host.
 *
 * @param nodes the cards, in the order the fleet's keeper lists them
 */
public record FleetConfiguration(List<NodeCard> nodes) {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /**
     * Copies the list and refuses a node or a station listed twice.
     *
     * @throws IllegalArgumentException if two cards name the same node of the same machine, or
     *                                  two stations have the same UUID
     */
    public FleetConfiguration {
        nodes = List.copyOf(nodes);
        Set<String> names = new LinkedHashSet<>();
        Set<UUID> stations = new LinkedHashSet<>();
        for (NodeCard card : nodes) {
            if (!names.add(card.machine() + "/" + card.node())) {
                throw new IllegalArgumentException("The fleet lists " + card.label() + " twice.");
            }
            for (NodeCard.Station station : card.stations()) {
                if (!stations.add(station.station())) {
                    throw new IllegalArgumentException("The fleet lists station " + station.station() + " twice.");
                }
            }
        }
    }

    /**
     * A configuration of some cards.
     *
     * @param nodes the cards
     * @return the configuration
     */
    public static FleetConfiguration of(List<NodeCard> nodes) {
        return new FleetConfiguration(nodes);
    }

    /**
     * Reads a configuration from its JSON: an object with a {@code nodes} array of cards.
     *
     * @param json the JSON text
     * @return the configuration
     * @throws IllegalArgumentException if the text is not a fleet configuration
     */
    public static FleetConfiguration parse(String json) {
        try {
            JsonNode root = JSON.readTree(json);
            JsonNode list = root == null ? null : root.get("nodes");
            if (list == null || !list.isArray()) {
                throw new IllegalArgumentException("A fleet configuration is an object with a nodes array.");
            }
            List<NodeCard> cards = new ArrayList<>();
            for (JsonNode one : list) {
                cards.add(NodeCard.read(one));
            }
            return new FleetConfiguration(cards);
        } catch (JacksonException e) {
            throw new IllegalArgumentException("The fleet configuration is not JSON: " + e.getOriginalMessage());
        }
    }

    /**
     * Reads the configuration a node keeps.
     *
     * @param file the node's fleet file
     * @return the configuration
     * @throws KourierException if the file cannot be read
     */
    public static FleetConfiguration read(Path file) {
        try {
            return parse(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new KourierException("The fleet configuration cannot be read: " + file, e);
        }
    }

    /**
     * The configuration as JSON.
     *
     * @return an object with a {@code nodes} array of cards
     */
    public String json() {
        ObjectNode root = JSON.createObjectNode();
        ArrayNode list = root.putArray("nodes");
        for (NodeCard card : nodes) {
            card.write(list.addObject());
        }
        return JSON.writeValueAsString(root);
    }

    /**
     * The curator stations of the fleet, whose moves the turn policy treats as the curator's.
     *
     * @return the station concept UUIDs
     */
    public Set<UUID> curators() {
        Set<UUID> curators = new LinkedHashSet<>();
        for (NodeCard card : nodes) {
            for (NodeCard.Station station : card.stations()) {
                if (station.role() == Role.CURATOR) {
                    curators.add(station.station());
                }
            }
        }
        return curators;
    }

    /**
     * A name for each station of the fleet, for a readable dump.
     *
     * @return the names by station concept UUID
     */
    public Map<UUID, String> stationNames() {
        Map<UUID, String> names = new LinkedHashMap<>();
        for (NodeCard card : nodes) {
            for (NodeCard.Station station : card.stations()) {
                names.put(station.station(), card.node() + " " + station.role().label().toLowerCase());
            }
        }
        return names;
    }

    /**
     * Gives the configuration to a node: keeps it in the node's home and writes the node's
     * registry file from it. Both files are replaced atomically.
     *
     * @param home the node's home; the node must be one of the configuration's
     * @param now  the publication time written to the registry file
     * @throws KourierException if the node is not in the configuration, a node on another
     *                          machine has no host, or a file cannot be written
     */
    public void apply(NodeHome home, Instant now) {
        NodeSettings settings = NodeSettings.read(home.settings());
        boolean listed = false;
        for (NodeCard card : nodes) {
            listed |= card.machine().equals(settings.machine()) && card.node().equals(settings.node());
        }
        if (!listed) {
            throw new KourierException("The fleet configuration does not list this node, " + settings.node()
                    + " on " + settings.machine() + ".");
        }
        writeRegistry(home, now);
        try {
            Path temporary = home.fleet().resolveSibling("fleet.json.tmp");
            Files.writeString(temporary, json(), StandardCharsets.UTF_8);
            Files.move(temporary, home.fleet(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new KourierException("The fleet configuration cannot be kept: " + home.fleet(), e);
        }
    }

    /**
     * Writes a node's registry file from the configuration.
     *
     * @param home the node's home
     * @param now  the publication time written to the registry file
     * @throws KourierException if a node on another machine has no host, or the file cannot be
     *                          written
     */
    void writeRegistry(NodeHome home, Instant now) {
        NodeSettings settings = NodeSettings.read(home.settings());
        UUID topic = KourierTerm.MAIL_TRIAGE.id();
        String view = "development latest";
        Set<UUID> assertOnly = Set.of(KourierTerm.ASSERT_MOVE.id(), KourierTerm.RETRACT_MOVE.id(),
                KourierTerm.REFINE_MOVE.id());
        Set<UUID> curatorMoves = Set.of(KourierTerm.ASSERT_MOVE.id(), KourierTerm.CHALLENGE_MOVE.id(),
                KourierTerm.CONCEDE_MOVE.id(), KourierTerm.RETRACT_MOVE.id());
        List<StationDeclaration> declarations = new ArrayList<>();
        Map<UUID, List<StationKey>> histories = new LinkedHashMap<>();
        UUID author = null;
        long priority = 0;
        // Role by role, so a station's match priority follows its place in the dialog.
        for (Role role : Role.values()) {
            for (NodeCard card : nodes) {
                String locator = locator(card, settings.machine());
                for (NodeCard.Station station : card.stations()) {
                    if (station.role() != role) {
                        continue;
                    }
                    priority++;
                    declarations.add(switch (role) {
                        case MAIL_ADAPTER -> new StationDeclaration(station.station(),
                                KourierTerm.MAIL_ADAPTER_STATION.id(), topic, Set.of(), priority, locator, false, view);
                        case SCORING -> new StationDeclaration(station.station(),
                                KourierTerm.SCORING_STATION.id(), topic, assertOnly, priority, locator, false, view);
                        case KERNEL -> new StationDeclaration(station.station(),
                                KourierTerm.KERNEL_STATION.id(), topic, Set.of(), priority, locator, false, view);
                        case CURATOR -> new StationDeclaration(station.station(),
                                KourierTerm.CURATOR_STATION.id(), topic, curatorMoves, priority, locator, true, view);
                    });
                    histories.put(station.station(), station.history());
                    if (author == null || (role == Role.CURATOR && !curators().contains(author))) {
                        author = station.station();
                    }
                }
            }
        }
        if (author == null) {
            throw new KourierException("A fleet configuration names at least one station.");
        }
        RegistryFileWriter.write(home.registry(), declarations, histories, author, now.toEpochMilli());
    }

    /** Where a node is reached from a machine: its folder on the same machine, scp on another. */
    private static String locator(NodeCard card, String fromMachine) {
        if (card.machine().equals(fromMachine)) {
            return Path.of(card.deliveryFolder()).toUri().toString();
        }
        if (card.host().isBlank()) {
            throw new KourierException("The fleet configuration gives no host for " + card.label()
                    + ", which is on another machine.");
        }
        return card.host() + ":" + card.deliveryFolder();
    }
}
