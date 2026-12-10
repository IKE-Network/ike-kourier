package network.ike.kourier.station.app;

import network.ike.kourier.KourierException;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.ServiceKey;
import network.ike.kourier.station.app.StationSettings.ServiceKind;
import network.ike.kourier.registry.RegistryFileWriter;
import network.ike.kourier.registry.ServiceDeclaration;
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
 * The configuration of a fleet: the card of every station in it. Each station of the fleet is given
 * the same configuration and writes its own registry file from it, so every station trusts the
 * same services and knows where each takes deliveries.
 *
 * <p>The configuration holds public keys only. A station on the same machine as the station that
 * reads the configuration is reached at its delivery folder; a station on another machine is
 * reached over scp at its card's host.
 *
 * @param stations the cards, in the order the fleet's keeper lists them
 */
public record FleetConfiguration(List<StationCard> stations) {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /**
     * Copies the list and refuses a station or a service listed twice.
     *
     * @throws IllegalArgumentException if two cards name the same station of the same machine, or
     *                                  two services have the same UUID
     */
    public FleetConfiguration {
        stations = List.copyOf(stations);
        Set<String> names = new LinkedHashSet<>();
        Set<UUID> services = new LinkedHashSet<>();
        for (StationCard card : stations) {
            if (!names.add(card.machine() + "/" + card.station())) {
                throw new IllegalArgumentException("The fleet lists " + card.label() + " twice.");
            }
            for (StationCard.Service service : card.services()) {
                if (!services.add(service.service())) {
                    throw new IllegalArgumentException("The fleet lists service " + service.service() + " twice.");
                }
            }
        }
    }

    /**
     * A configuration of some cards.
     *
     * @param stations the cards
     * @return the configuration
     */
    public static FleetConfiguration of(List<StationCard> stations) {
        return new FleetConfiguration(stations);
    }

    /**
     * Reads a configuration from its JSON: an object with a {@code stations} array of cards.
     *
     * @param json the JSON text
     * @return the configuration
     * @throws IllegalArgumentException if the text is not a fleet configuration
     */
    public static FleetConfiguration parse(String json) {
        try {
            JsonNode root = JSON.readTree(json);
            JsonNode list = root == null ? null : root.get("stations");
            if (list == null || !list.isArray()) {
                throw new IllegalArgumentException("A fleet configuration is an object with a stations array.");
            }
            List<StationCard> cards = new ArrayList<>();
            for (JsonNode one : list) {
                cards.add(StationCard.read(one));
            }
            return new FleetConfiguration(cards);
        } catch (JacksonException e) {
            throw new IllegalArgumentException("The fleet configuration is not JSON: " + e.getOriginalMessage());
        }
    }

    /**
     * Reads the configuration a station keeps.
     *
     * @param file the station's fleet file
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
     * @return an object with a {@code stations} array of cards
     */
    public String json() {
        ObjectNode root = JSON.createObjectNode();
        ArrayNode list = root.putArray("stations");
        for (StationCard card : stations) {
            card.write(list.addObject());
        }
        return JSON.writeValueAsString(root);
    }

    /**
     * The curator services of the fleet, whose moves the turn policy treats as the curator's.
     *
     * @return the service concept UUIDs
     */
    public Set<UUID> curators() {
        Set<UUID> curators = new LinkedHashSet<>();
        for (StationCard card : stations) {
            for (StationCard.Service service : card.services()) {
                if (service.role() == ServiceKind.CURATOR) {
                    curators.add(service.service());
                }
            }
        }
        return curators;
    }

    /**
     * A name for each service of the fleet, for a readable dump.
     *
     * @return the names by service concept UUID
     */
    public Map<UUID, String> serviceNames() {
        Map<UUID, String> names = new LinkedHashMap<>();
        for (StationCard card : stations) {
            for (StationCard.Service service : card.services()) {
                names.put(service.service(), card.station() + " " + service.role().label().toLowerCase());
            }
        }
        return names;
    }

    /**
     * Gives the configuration to a station: keeps it in the station's home and writes the station's
     * registry file from it. Both files are replaced atomically.
     *
     * @param home the station's home; the station must be one of the configuration's
     * @param now  the publication time written to the registry file
     * @throws KourierException if the station is not in the configuration, a station on another
     *                          machine has no host, or a file cannot be written
     */
    public void apply(StationHome home, Instant now) {
        StationSettings settings = StationSettings.read(home.settings());
        boolean listed = false;
        for (StationCard card : stations) {
            listed |= card.machine().equals(settings.machine()) && card.station().equals(settings.station());
        }
        if (!listed) {
            throw new KourierException("The fleet configuration does not list this station, " + settings.station()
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
     * Writes a station's registry file from the configuration.
     *
     * @param home the station's home
     * @param now  the publication time written to the registry file
     * @throws KourierException if a station on another machine has no host, or the file cannot be
     *                          written
     */
    void writeRegistry(StationHome home, Instant now) {
        StationSettings settings = StationSettings.read(home.settings());
        UUID topic = KourierTerm.MAIL_TRIAGE.id();
        String view = "development latest";
        Set<UUID> assertOnly = Set.of(KourierTerm.ASSERT_MOVE.id(), KourierTerm.RETRACT_MOVE.id(),
                KourierTerm.REFINE_MOVE.id());
        Set<UUID> curatorMoves = Set.of(KourierTerm.ASSERT_MOVE.id(), KourierTerm.CHALLENGE_MOVE.id(),
                KourierTerm.CONCEDE_MOVE.id(), KourierTerm.RETRACT_MOVE.id());
        List<ServiceDeclaration> declarations = new ArrayList<>();
        Map<UUID, List<ServiceKey>> histories = new LinkedHashMap<>();
        UUID author = null;
        long priority = 0;
        // ServiceKind by role, so a service's match priority follows its place in the dialog.
        for (ServiceKind role : ServiceKind.values()) {
            for (StationCard card : stations) {
                String locator = locator(card, settings.machine());
                for (StationCard.Service service : card.services()) {
                    if (service.role() != role) {
                        continue;
                    }
                    priority++;
                    declarations.add(switch (role) {
                        case MAIL_ADAPTER -> new ServiceDeclaration(service.service(),
                                KourierTerm.MAIL_ADAPTER_SERVICE.id(), topic, Set.of(), priority, locator, false, view);
                        case SCORING -> new ServiceDeclaration(service.service(),
                                KourierTerm.SCORING_SERVICE.id(), topic, assertOnly, priority, locator, false, view);
                        case KERNEL -> new ServiceDeclaration(service.service(),
                                KourierTerm.KERNEL_SERVICE.id(), topic, Set.of(), priority, locator, false, view);
                        case CURATOR -> new ServiceDeclaration(service.service(),
                                KourierTerm.CURATOR_SERVICE.id(), topic, curatorMoves, priority, locator, true, view);
                    });
                    histories.put(service.service(), service.history());
                    if (author == null || (role == ServiceKind.CURATOR && !curators().contains(author))) {
                        author = service.service();
                    }
                }
            }
        }
        if (author == null) {
            throw new KourierException("A fleet configuration names at least one service.");
        }
        RegistryFileWriter.write(home.registry(), declarations, histories, author, now.toEpochMilli());
    }

    /** Where a station is reached from a machine: its folder on the same machine, scp on another. */
    private static String locator(StationCard card, String fromMachine) {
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
