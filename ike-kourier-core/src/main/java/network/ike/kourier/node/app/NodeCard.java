package network.ike.kourier.node.app;

import network.ike.kourier.StationKey;
import network.ike.kourier.keys.FileKeyVault;
import network.ike.kourier.node.app.NodeSettings.Role;
import network.ike.kourier.node.file.FileKourierNode;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * What a node tells the rest of its fleet about itself: where it takes deliveries, and each of
 * its stations with the public halves of its keys. A card holds no private key.
 *
 * @param host           the name other machines reach the node's machine by over SSH, or empty
 *                       when nobody has said; the node does not know it, the fleet's keeper does
 * @param machine        the machine's name in the fleet
 * @param node           the node's name on its machine
 * @param deliveryFolder the absolute path of the node's delivery folder on its machine
 * @param stations       the node's stations
 */
public record NodeCard(String host, String machine, String node, String deliveryFolder, List<Station> stations) {

    /**
     * One station of a node.
     *
     * @param role    the role the station plays
     * @param station the station concept's UUID
     * @param keys    the station's keys, oldest first
     */
    public record Station(Role role, UUID station, List<Key> keys) {

        /**
         * Copies the list.
         */
        public Station {
            keys = List.copyOf(keys);
        }

        /**
         * The keys as the registry writer takes them.
         *
         * @return the public halves, oldest first
         */
        public List<StationKey> history() {
            List<StationKey> history = new ArrayList<>();
            for (Key key : keys) {
                history.add(StationKey.published(station, key.semantic(), key.signing(), key.encryption()));
            }
            return history;
        }
    }

    /**
     * The public halves of one station key.
     *
     * @param semantic   the UUID of the Station key semantic
     * @param signing    the 32 raw bytes of the Ed25519 public key
     * @param encryption the 32 raw bytes of the X25519 public key
     */
    public record Key(UUID semantic, byte[] signing, byte[] encryption) {
    }

    /**
     * Copies the list.
     */
    public NodeCard {
        stations = List.copyOf(stations);
    }

    /**
     * The card of a node that has been created.
     *
     * @param home the node's home
     * @param host the name other machines reach this machine by, or empty
     * @return the card
     */
    public static NodeCard of(NodeHome home, String host) {
        NodeSettings settings = NodeSettings.read(home.settings());
        FileKeyVault vault = new FileKeyVault(home.keys());
        List<Station> stations = new ArrayList<>();
        for (Map.Entry<Role, UUID> station : settings.stations().entrySet()) {
            List<Key> keys = new ArrayList<>();
            for (StationKey key : vault.history(station.getValue())) {
                keys.add(new Key(key.keySemantic(), key.publicKey(), key.encryptionPublicKey()));
            }
            stations.add(new Station(station.getKey(), station.getValue(), keys));
        }
        return new NodeCard(host, settings.machine(), settings.node(),
                home.node().resolve(FileKourierNode.DELIVERY_FOLDER).toString(), stations);
    }

    /**
     * The name a person reads for the node.
     *
     * @return the node's name and its machine's
     */
    public String label() {
        return node + " on " + machine;
    }

    /**
     * Writes the card into a JSON object.
     *
     * @param json the object to fill
     */
    public void write(ObjectNode json) {
        json.put("host", host);
        json.put("machine", machine);
        json.put("node", node);
        json.put("deliveryFolder", deliveryFolder);
        ArrayNode list = json.putArray("stations");
        Base64.Encoder base64 = Base64.getEncoder();
        for (Station station : stations) {
            ObjectNode one = list.addObject();
            one.put("role", station.role().key());
            one.put("station", station.station().toString());
            ArrayNode keys = one.putArray("keys");
            for (Key key : station.keys()) {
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
    public static NodeCard read(JsonNode json) {
        Base64.Decoder base64 = Base64.getDecoder();
        List<Station> stations = new ArrayList<>();
        for (JsonNode one : required(json, "stations")) {
            List<Key> keys = new ArrayList<>();
            for (JsonNode k : required(one, "keys")) {
                keys.add(new Key(UUID.fromString(text(k, "semantic")), base64.decode(text(k, "signing")),
                        base64.decode(text(k, "encryption"))));
            }
            stations.add(new Station(Role.of(text(one, "role")), UUID.fromString(text(one, "station")), keys));
        }
        JsonNode host = json.get("host");
        return new NodeCard(host == null || host.isNull() ? "" : host.asString(), text(json, "machine"),
                text(json, "node"), text(json, "deliveryFolder"), stations);
    }

    private static JsonNode required(JsonNode json, String field) {
        JsonNode value = json.get(field);
        if (value == null || value.isNull()) {
            throw new IllegalArgumentException("A node card has a " + field + " field.");
        }
        return value;
    }

    private static String text(JsonNode json, String field) {
        return required(json, field).asString();
    }
}
