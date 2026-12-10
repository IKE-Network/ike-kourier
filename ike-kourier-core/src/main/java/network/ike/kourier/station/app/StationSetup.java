package network.ike.kourier.station.app;

import network.ike.kourier.Ids;
import network.ike.kourier.KourierException;
import network.ike.kourier.ServiceKey;
import network.ike.kourier.keys.FileKeyVault;
import network.ike.kourier.station.app.StationSettings.ServiceKind;
import network.ike.kourier.station.file.FileKourierStation;

import java.io.IOException;
import java.nio.file.Files;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Sets a station up on a machine: the home folder, a key for each service the station plays, the
 * settings file and the registry file.
 *
 * <p>A new station stands alone: its registry names only its own services, each reached at the
 * station's own delivery folder. It joins a fleet when it is given a {@link FleetConfiguration}.
 *
 * <p>A creation changes nothing it finds: a service that has a key keeps it, and settings that
 * exist are kept. Only the registry file is written again, from the fleet configuration the
 * station has, or from its own services when it has none.
 */
public final class StationSetup {

    private static final UUID NAMESPACE = Ids.t5(Ids.STARTER_SET, "Kourier station services");

    private StationSetup() {
    }

    /**
     * The service concept of a role on a station. The same machine, station and role always give the
     * same UUID.
     *
     * @param machine the machine's name in the fleet
     * @param station    the station's name on its machine
     * @param role    the role
     * @return the service concept's UUID
     */
    public static UUID service(String machine, String station, ServiceKind role) {
        return Ids.t5(NAMESPACE, machine + " " + station + " " + role.key() + " service");
    }

    /**
     * Creates the station, or completes its creation. A station that exists keeps its roles.
     *
     * @param home  the station's home
     * @param roles the roles the station's services play, when the station is new
     * @param now   the publication time written to the registry file
     * @return the station's settings
     * @throws KourierException if a folder or file cannot be made
     */
    public static StationSettings create(StationHome home, java.util.Collection<ServiceKind> roles, Instant now) {
        try {
            Files.createDirectories(home.folder());
            Files.createDirectories(home.spool());
            Files.createDirectories(home.log().getParent());
        } catch (IOException e) {
            throw new KourierException("The station's home cannot be made: " + home.folder(), e);
        }
        StationSettings settings;
        if (Files.isRegularFile(home.settings())) {
            settings = StationSettings.read(home.settings());
        } else {
            String machine = StationHome.machine();
            Map<ServiceKind, UUID> services = new LinkedHashMap<>();
            for (ServiceKind role : ServiceKind.values()) {
                if (roles.contains(role)) {
                    services.put(role, service(machine, home.name(), role));
                }
            }
            if (services.isEmpty()) {
                throw new KourierException("A station plays at least one role.");
            }
            settings = new StationSettings(machine, home.name(), Duration.ofSeconds(5), Duration.ofSeconds(10), 16L, services);
            settings.write(home.settings());
        }
        FileKeyVault vault = new FileKeyVault(home.keys());
        Map<UUID, List<ServiceKey>> histories = new LinkedHashMap<>();
        for (UUID service : settings.services().values()) {
            if (!vault.services().contains(service)) {
                vault.enroll(service);
            }
            histories.put(service, vault.history(service));
        }
        FileKourierStation.open(home.station(), keySemantic -> java.util.Optional.empty());
        if (Files.isRegularFile(home.fleet())) {
            FleetConfiguration.read(home.fleet()).writeRegistry(home, now);
        } else {
            FleetConfiguration.of(List.of(StationCard.of(home, ""))).writeRegistry(home, now);
        }
        return settings;
    }

    /**
     * The delivery locator of the station's own delivery folder.
     *
     * @param home the station's home
     * @return the folder as a file URI
     */
    public static String locator(StationHome home) {
        return home.station().resolve(FileKourierStation.DELIVERY_FOLDER).toUri().toString();
    }
}
