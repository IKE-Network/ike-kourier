package network.ike.kourier.node.app;

import network.ike.kourier.Ids;
import network.ike.kourier.KourierException;
import network.ike.kourier.StationKey;
import network.ike.kourier.keys.FileKeyVault;
import network.ike.kourier.node.app.NodeSettings.Role;
import network.ike.kourier.node.file.FileKourierNode;

import java.io.IOException;
import java.nio.file.Files;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Sets a node up on a machine: the home folder, a key for each station the node plays, the
 * settings file and the registry file.
 *
 * <p>A new node stands alone: its registry names only its own stations, each reached at the
 * node's own delivery folder. It joins a fleet when it is given a {@link FleetConfiguration}.
 *
 * <p>A creation changes nothing it finds: a station that has a key keeps it, and settings that
 * exist are kept. Only the registry file is written again, from the fleet configuration the
 * node has, or from its own stations when it has none.
 */
public final class NodeSetup {

    private static final UUID NAMESPACE = Ids.t5(Ids.STARTER_SET, "Kourier node stations");

    private NodeSetup() {
    }

    /**
     * The station concept of a role on a node. The same machine, node and role always give the
     * same UUID.
     *
     * @param machine the machine's name in the fleet
     * @param node    the node's name on its machine
     * @param role    the role
     * @return the station concept's UUID
     */
    public static UUID station(String machine, String node, Role role) {
        return Ids.t5(NAMESPACE, machine + " " + node + " " + role.key() + " station");
    }

    /**
     * Creates the node, or completes its creation. A node that exists keeps its roles.
     *
     * @param home  the node's home
     * @param roles the roles the node's stations play, when the node is new
     * @param now   the publication time written to the registry file
     * @return the node's settings
     * @throws KourierException if a folder or file cannot be made
     */
    public static NodeSettings create(NodeHome home, java.util.Collection<Role> roles, Instant now) {
        try {
            Files.createDirectories(home.folder());
            Files.createDirectories(home.spool());
            Files.createDirectories(home.log().getParent());
        } catch (IOException e) {
            throw new KourierException("The node's home cannot be made: " + home.folder(), e);
        }
        NodeSettings settings;
        if (Files.isRegularFile(home.settings())) {
            settings = NodeSettings.read(home.settings());
        } else {
            String machine = NodeHome.machine();
            Map<Role, UUID> stations = new LinkedHashMap<>();
            for (Role role : Role.values()) {
                if (roles.contains(role)) {
                    stations.put(role, station(machine, home.name(), role));
                }
            }
            if (stations.isEmpty()) {
                throw new KourierException("A node plays at least one role.");
            }
            settings = new NodeSettings(machine, home.name(), Duration.ofSeconds(5), Duration.ofSeconds(10), 16L, stations);
            settings.write(home.settings());
        }
        FileKeyVault vault = new FileKeyVault(home.keys());
        Map<UUID, List<StationKey>> histories = new LinkedHashMap<>();
        for (UUID station : settings.stations().values()) {
            if (!vault.stations().contains(station)) {
                vault.enroll(station);
            }
            histories.put(station, vault.history(station));
        }
        FileKourierNode.open(home.node(), keySemantic -> java.util.Optional.empty());
        if (Files.isRegularFile(home.fleet())) {
            FleetConfiguration.read(home.fleet()).writeRegistry(home, now);
        } else {
            FleetConfiguration.of(List.of(NodeCard.of(home, ""))).writeRegistry(home, now);
        }
        return settings;
    }

    /**
     * The delivery locator of the node's own delivery folder.
     *
     * @param home the node's home
     * @return the folder as a file URI
     */
    public static String locator(NodeHome home) {
        return home.node().resolve(FileKourierNode.DELIVERY_FOLDER).toUri().toString();
    }
}
