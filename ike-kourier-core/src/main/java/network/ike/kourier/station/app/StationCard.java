package network.ike.kourier.station.app;

import network.ike.kourier.ServiceKey;
import network.ike.kourier.keys.FileKeyVault;
import network.ike.kourier.station.app.StationSettings.ServiceKind;
import network.ike.kourier.station.file.FileKourierStation;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * What a station tells the rest of its fleet about itself: where it takes deliveries, and each of
 * its services with the public halves of its keys. A card holds no private key.
 *
 * @param host           the name other machines reach the station's machine by over SSH, or empty
 *                       when nobody has said; the station does not know it, the fleet's keeper does
 * @param machine        the machine's name in the fleet
 * @param station           the station's name on its machine
 * @param deliveryFolder the absolute path of the station's delivery folder on its machine
 * @param services       the station's services
 */
public record StationCard(String host, String machine, String station, String deliveryFolder, List<Service> services) {

    /**
     * One service of a station.
     *
     * @param role    the role the service plays
     * @param service the service concept's UUID
     * @param keys    the service's keys, oldest first
     */
    public record Service(ServiceKind role, UUID service, List<Key> keys) {

        /**
         * Copies the list.
         */
        public Service {
            keys = List.copyOf(keys);
        }

        /**
         * The keys as the registry writer takes them.
         *
         * @return the public halves, oldest first
         */
        public List<ServiceKey> history() {
            List<ServiceKey> history = new ArrayList<>();
            for (Key key : keys) {
                history.add(ServiceKey.published(service, key.semantic(), key.signing(), key.encryption()));
            }
            return history;
        }
    }

    /**
     * The public halves of one service key.
     *
     * @param semantic   the UUID of the Service key semantic
     * @param signing    the 32 raw bytes of the Ed25519 public key
     * @param encryption the 32 raw bytes of the X25519 public key
     */
    public record Key(UUID semantic, byte[] signing, byte[] encryption) {
    }

    /**
     * Copies the list.
     */
    public StationCard {
        services = List.copyOf(services);
    }

    /**
     * The card of a station that has been created.
     *
     * @param home the station's home
     * @param host the name other machines reach this machine by, or empty
     * @return the card
     */
    public static StationCard of(StationHome home, String host) {
        StationSettings settings = StationSettings.read(home.settings());
        FileKeyVault vault = new FileKeyVault(home.keys());
        List<Service> services = new ArrayList<>();
        for (Map.Entry<ServiceKind, UUID> service : settings.services().entrySet()) {
            List<Key> keys = new ArrayList<>();
            for (ServiceKey key : vault.history(service.getValue())) {
                keys.add(new Key(key.keySemantic(), key.publicKey(), key.encryptionPublicKey()));
            }
            services.add(new Service(service.getKey(), service.getValue(), keys));
        }
        return new StationCard(host, settings.machine(), settings.station(),
                home.station().resolve(FileKourierStation.DELIVERY_FOLDER).toString(), services);
    }

    /**
     * The name a person reads for the station.
     *
     * @return the station's name and its machine's
     */
    public String label() {
        return station + " on " + machine;
    }

    /**
     * Writes the card into a JSON object.
     *
     * @param json the object to fill
     */
    public void write(ObjectNode json) {
        json.put("host", host);
        json.put("machine", machine);
        json.put("station", station);
        json.put("deliveryFolder", deliveryFolder);
        ArrayNode list = json.putArray("services");
        Base64.Encoder base64 = Base64.getEncoder();
        for (Service service : services) {
            ObjectNode one = list.addObject();
            one.put("role", service.role().key());
            one.put("service", service.service().toString());
            ArrayNode keys = one.putArray("keys");
            for (Key key : service.keys()) {
                ObjectNode k = keys.addObject();
                k.put("semantic", key.semantic().toString());
                k.put("signing", base64.encodeToString(key.signing()));
                k.put("encryption", base64.encodeToString(key.encryption()));
            }
        }
    }

    /**
     * Reads a card from a JSON object.
     *
     * @param json the object
     * @return the card
     * @throws IllegalArgumentException if a field is missing or is not what it should be
     */
    public static StationCard read(JsonNode json) {
        Base64.Decoder base64 = Base64.getDecoder();
        List<Service> services = new ArrayList<>();
        for (JsonNode one : required(json, "services")) {
            List<Key> keys = new ArrayList<>();
            for (JsonNode k : required(one, "keys")) {
                keys.add(new Key(UUID.fromString(text(k, "semantic")), base64.decode(text(k, "signing")),
                        base64.decode(text(k, "encryption"))));
            }
            services.add(new Service(ServiceKind.of(text(one, "role")), UUID.fromString(text(one, "service")), keys));
        }
        JsonNode host = json.get("host");
        return new StationCard(host == null || host.isNull() ? "" : host.asString(), text(json, "machine"),
                text(json, "station"), text(json, "deliveryFolder"), services);
    }

    private static JsonNode required(JsonNode json, String field) {
        JsonNode value = json.get(field);
        if (value == null || value.isNull()) {
            throw new IllegalArgumentException("A station card has a " + field + " field.");
        }
        return value;
    }

    private static String text(JsonNode json, String field) {
        return required(json, field).asString();
    }
}
