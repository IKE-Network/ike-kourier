package network.ike.kourier.registry;

import network.ike.kourier.Ids;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.StationKey;
import network.ike.kourier.golden.GoldenKouriers;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The five golden stations as declarations for the registry writer, with their golden keys, and
 * a few invented stations and topics for the tests of this package.
 */
final class GoldenStations {

    /** The topic every golden station handles. */
    static final UUID TOPIC = KourierTerm.MAIL_TRIAGE.id();

    /** The author of the golden registry. */
    static final UUID AUTHOR = GoldenKouriers.station("Golden curator");

    /** The time of the golden registry's STAMP. */
    static final long TIME = Instant.parse("2026-12-01T00:00:00Z").toEpochMilli();

    private static final Map<String, KourierTerm> KINDS = kinds();

    private GoldenStations() {
    }

    private static Map<String, KourierTerm> kinds() {
        Map<String, KourierTerm> kinds = new LinkedHashMap<>();
        kinds.put("Golden mail adapter", KourierTerm.MAIL_ADAPTER_STATION);
        kinds.put("Golden scoring station", KourierTerm.SCORING_STATION);
        kinds.put("Golden language station", KourierTerm.LANGUAGE_STATION);
        kinds.put("Golden kernel", KourierTerm.KERNEL_STATION);
        kinds.put("Golden curator", KourierTerm.CURATOR_STATION);
        return kinds;
    }

    /** The names of the golden stations, in registry order. */
    static List<String> names() {
        return List.copyOf(KINDS.keySet());
    }

    /** The golden stations' declarations, in registry order, as {@code GoldenKouriers.registry()} states them. */
    static List<StationDeclaration> declarations() {
        Set<UUID> assertOnly = Set.of(KourierTerm.ASSERT_MOVE.id(), KourierTerm.RETRACT_MOVE.id(),
                KourierTerm.REFINE_MOVE.id());
        Set<UUID> curatorMoves = Set.of(KourierTerm.ASSERT_MOVE.id(), KourierTerm.CHALLENGE_MOVE.id(),
                KourierTerm.CONCEDE_MOVE.id(), KourierTerm.RETRACT_MOVE.id());
        List<StationDeclaration> declarations = new ArrayList<>();
        long priority = 0;
        for (Map.Entry<String, KourierTerm> entry : KINDS.entrySet()) {
            priority++;
            KourierTerm kind = entry.getValue();
            Set<UUID> moves = switch (kind) {
                case SCORING_STATION, LANGUAGE_STATION -> assertOnly;
                case CURATOR_STATION -> curatorMoves;
                default -> Set.of();
            };
            declarations.add(new StationDeclaration(GoldenKouriers.station(entry.getKey()), kind.id(), TOPIC,
                    moves, priority, "file:/var/kourier/" + entry.getKey().toLowerCase().replace(' ', '-') + "/in",
                    kind == KourierTerm.LANGUAGE_STATION || kind == KourierTerm.CURATOR_STATION,
                    "development latest"));
        }
        return declarations;
    }

    /** The golden stations' key histories: one golden key each. */
    static Map<UUID, List<StationKey>> histories() {
        Map<UUID, List<StationKey>> histories = new LinkedHashMap<>();
        for (String name : KINDS.keySet()) {
            histories.put(GoldenKouriers.station(name), List.of(GoldenKouriers.key(name)));
        }
        return histories;
    }

    /** The bytes of {@code golden/stations.registry.pb} as committed. */
    static byte[] goldenFile() throws IOException {
        return Files.readAllBytes(Path.of("golden", "stations.registry.pb"));
    }

    /** An invented concept for a test, derived from its name. */
    static UUID invented(String name) {
        return Ids.t5(GoldenKouriers.NAMESPACE, "registry test|" + name);
    }

    /** A test key of an invented station, derived from the station and the key's number. */
    static StationKey testKey(UUID station, int number) {
        return StationKey.testKeyFromSeed(station, number, "registry test key|" + station + "|" + number);
    }

    /** A declaration of an invented reading station for a topic. */
    static StationDeclaration declaration(UUID station, UUID topic, long priority, boolean readsContent) {
        return new StationDeclaration(station, KourierTerm.LANGUAGE_STATION.id(), topic,
                Set.of(KourierTerm.ASSERT_MOVE.id()), priority, "file:/var/kourier/" + station + "/in",
                readsContent, "development latest");
    }
}
