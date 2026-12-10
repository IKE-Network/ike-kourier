package network.ike.kourier.registry;

import network.ike.kourier.Ids;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.ServiceKey;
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
 * The five golden services as declarations for the registry writer, with their golden keys, and
 * a few invented services and topics for the tests of this package.
 */
final class GoldenServices {

    /** The topic every golden service handles. */
    static final UUID TOPIC = KourierTerm.MAIL_TRIAGE.id();

    /** The author of the golden registry. */
    static final UUID AUTHOR = GoldenKouriers.service("Golden curator");

    /** The time of the golden registry's STAMP. */
    static final long TIME = Instant.parse("2026-12-01T00:00:00Z").toEpochMilli();

    private static final Map<String, KourierTerm> KINDS = kinds();

    private GoldenServices() {
    }

    private static Map<String, KourierTerm> kinds() {
        Map<String, KourierTerm> kinds = new LinkedHashMap<>();
        kinds.put("Golden mail adapter", KourierTerm.MAIL_ADAPTER_SERVICE);
        kinds.put("Golden scoring service", KourierTerm.SCORING_SERVICE);
        kinds.put("Golden language service", KourierTerm.LANGUAGE_SERVICE);
        kinds.put("Golden kernel", KourierTerm.KERNEL_SERVICE);
        kinds.put("Golden curator", KourierTerm.CURATOR_SERVICE);
        return kinds;
    }

    /** The names of the golden services, in registry order. */
    static List<String> names() {
        return List.copyOf(KINDS.keySet());
    }

    /** The golden services' declarations, in registry order, as {@code GoldenKouriers.registry()} states them. */
    static List<ServiceDeclaration> declarations() {
        Set<UUID> assertOnly = Set.of(KourierTerm.ASSERT_MOVE.id(), KourierTerm.RETRACT_MOVE.id(),
                KourierTerm.REFINE_MOVE.id());
        Set<UUID> curatorMoves = Set.of(KourierTerm.ASSERT_MOVE.id(), KourierTerm.CHALLENGE_MOVE.id(),
                KourierTerm.CONCEDE_MOVE.id(), KourierTerm.RETRACT_MOVE.id());
        List<ServiceDeclaration> declarations = new ArrayList<>();
        long priority = 0;
        for (Map.Entry<String, KourierTerm> entry : KINDS.entrySet()) {
            priority++;
            KourierTerm kind = entry.getValue();
            Set<UUID> moves = switch (kind) {
                case SCORING_SERVICE, LANGUAGE_SERVICE -> assertOnly;
                case CURATOR_SERVICE -> curatorMoves;
                default -> Set.of();
            };
            declarations.add(new ServiceDeclaration(GoldenKouriers.service(entry.getKey()), kind.id(), TOPIC,
                    moves, priority, "file:/var/kourier/" + entry.getKey().toLowerCase().replace(' ', '-') + "/in",
                    kind == KourierTerm.LANGUAGE_SERVICE || kind == KourierTerm.CURATOR_SERVICE,
                    "development latest"));
        }
        return declarations;
    }

    /** The golden services' key histories: one golden key each. */
    static Map<UUID, List<ServiceKey>> histories() {
        Map<UUID, List<ServiceKey>> histories = new LinkedHashMap<>();
        for (String name : KINDS.keySet()) {
            histories.put(GoldenKouriers.service(name), List.of(GoldenKouriers.key(name)));
        }
        return histories;
    }

    /** The bytes of {@code golden/services.registry.pb} as committed. */
    static byte[] goldenFile() throws IOException {
        return Files.readAllBytes(Path.of("golden", "services.registry.pb"));
    }

    /** An invented concept for a test, derived from its name. */
    static UUID invented(String name) {
        return Ids.t5(GoldenKouriers.NAMESPACE, "registry test|" + name);
    }

    /** A test key of an invented service, derived from the service and the key's number. */
    static ServiceKey testKey(UUID service, int number) {
        return ServiceKey.testKeyFromSeed(service, number, "registry test key|" + service + "|" + number);
    }

    /** A declaration of an invented reading service for a topic. */
    static ServiceDeclaration declaration(UUID service, UUID topic, long priority, boolean readsContent) {
        return new ServiceDeclaration(service, KourierTerm.LANGUAGE_SERVICE.id(), topic,
                Set.of(KourierTerm.ASSERT_MOVE.id()), priority, "file:/var/kourier/" + service + "/in",
                readsContent, "development latest");
    }
}
