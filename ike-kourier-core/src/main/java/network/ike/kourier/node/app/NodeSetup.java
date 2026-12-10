package network.ike.kourier.node.app;

import network.ike.kourier.Ids;
import network.ike.kourier.KourierException;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.StationKey;
import network.ike.kourier.keys.FileKeyVault;
import network.ike.kourier.node.app.NodeSettings.Role;
import network.ike.kourier.node.file.FileKourierNode;
import network.ike.kourier.registry.RegistryFileWriter;
import network.ike.kourier.registry.StationDeclaration;

import java.io.IOException;
import java.nio.file.Files;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Sets a node up on a machine: the home folder, a key for each station the node plays, the
 * settings file and the registry file.
 *
 * <p>The node it makes stands alone. Its registry names only this machine's stations, each
 * reached at the node's own delivery folder, so its kouriers go to no other machine. A fleet
 * whose nodes exchange kouriers needs one registry that names every machine's stations with
 * their public keys; how that registry is written and carried to each machine is not settled,
 * and this class does not do it.
 *
 * <p>A set-up changes nothing it finds: a station that has a key keeps it, and settings that
 * exist are kept. Only the registry file is written again, from the keys and settings there
 * are.
 */
public final class NodeSetup {

    private static final UUID NAMESPACE = Ids.t5(Ids.STARTER_SET, "Kourier node stations");

    private NodeSetup() {
    }

    /**
     * The station concept of a role on a machine. The same machine and role always give the
     * same UUID.
     *
     * @param machine the machine's name in the fleet
     * @param role    the role
     * @return the station concept's UUID
     */
    public static UUID station(String machine, Role role) {
        return Ids.t5(NAMESPACE, machine + " " + role.key() + " station");
    }

    /**
     * Sets the node up, or completes a set-up.
     *
     * @param home the node's home
     * @param now  the publication time written to the registry file
     * @return the node's settings
     * @throws KourierException if a folder or file cannot be made
     */
    public static NodeSettings initialise(NodeHome home, Instant now) {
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
                stations.put(role, station(machine, role));
            }
            settings = new NodeSettings(machine, Duration.ofSeconds(5), Duration.ofSeconds(10), 16L, stations);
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
        RegistryFileWriter.write(home.registry(), declarations(home, settings), histories,
                settings.stations().get(Role.CURATOR), now.toEpochMilli());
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

    private static List<StationDeclaration> declarations(NodeHome home, NodeSettings settings) {
        UUID topic = KourierTerm.MAIL_TRIAGE.id();
        String locator = locator(home);
        String view = "development latest";
        Set<UUID> assertOnly = Set.of(KourierTerm.ASSERT_MOVE.id(), KourierTerm.RETRACT_MOVE.id(),
                KourierTerm.REFINE_MOVE.id());
        Set<UUID> curatorMoves = Set.of(KourierTerm.ASSERT_MOVE.id(), KourierTerm.CHALLENGE_MOVE.id(),
                KourierTerm.CONCEDE_MOVE.id(), KourierTerm.RETRACT_MOVE.id());
        List<StationDeclaration> declarations = new ArrayList<>();
        long priority = 0;
        for (Map.Entry<Role, UUID> station : settings.stations().entrySet()) {
            priority++;
            declarations.add(switch (station.getKey()) {
                case MAIL_ADAPTER -> new StationDeclaration(station.getValue(),
                        KourierTerm.MAIL_ADAPTER_STATION.id(), topic, Set.of(), priority, locator, false, view);
                case SCORING -> new StationDeclaration(station.getValue(),
                        KourierTerm.SCORING_STATION.id(), topic, assertOnly, priority, locator, false, view);
                case KERNEL -> new StationDeclaration(station.getValue(),
                        KourierTerm.KERNEL_STATION.id(), topic, Set.of(), priority, locator, false, view);
                case CURATOR -> new StationDeclaration(station.getValue(),
                        KourierTerm.CURATOR_STATION.id(), topic, curatorMoves, priority, locator, true, view);
            });
        }
        return declarations;
    }
}
