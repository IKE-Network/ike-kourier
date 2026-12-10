package network.ike.kourier;

import dev.ikm.tinkar.schema.Field;
import dev.ikm.tinkar.schema.PublicId;
import dev.ikm.tinkar.schema.SemanticChronology;
import dev.ikm.tinkar.schema.TinkarMsg;
import network.ike.kourier.api.CapabilityRegistry;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * A station registry read from a file of length-delimited {@code TinkarMsg} messages: station
 * concepts, Station key semantics and Station capability semantics.
 *
 * <p>The file is a node's trust anchor in v0. The owner places it on each node, and it is not
 * sealed. A key it does not list verifies nothing.
 */
public final class RegistryFile implements CapabilityRegistry {

    private final Map<UUID, StationKey> keys = new LinkedHashMap<>();
    private final List<Capability> capabilities = new ArrayList<>();
    private final Subsumption subsumption;

    private RegistryFile(Subsumption subsumption) {
        this.subsumption = subsumption;
    }

    /**
     * Reads a registry file.
     *
     * @param bytes       the file's bytes
     * @param subsumption how the registry tells that one topic is a kind of another
     * @return the registry
     */
    public static RegistryFile read(byte[] bytes, Subsumption subsumption) {
        RegistryFile registry = new RegistryFile(subsumption);
        InputStream in = new ByteArrayInputStream(bytes);
        try {
            TinkarMsg message;
            while ((message = TinkarMsg.parseDelimitedFrom(in)) != null) {
                if (message.hasSemanticChronology()) {
                    registry.add(message.getSemanticChronology());
                }
            }
        } catch (IOException e) {
            throw new KourierException("The registry file could not be read.", e);
        }
        return registry;
    }

    private void add(SemanticChronology semantic) {
        UUID pattern = Ids.uuid(semantic.getPatternForSemanticPublicId());
        UUID station = Ids.uuid(semantic.getReferencedComponentPublicId());
        List<Field> fields = semantic.getSemanticVersions(semantic.getSemanticVersionsCount() - 1).getFieldsList();
        if (pattern.equals(KourierPattern.STATION_KEY.id())) {
            UUID id = Ids.uuid(semantic.getPublicId());
            byte[] publicKey = fields.get(KourierPattern.STATION_KEY.indexOf("Public key")).getBytesValue()
                    .toByteArray();
            byte[] encryptionKey = fields.get(KourierPattern.STATION_KEY.indexOf("Encryption public key"))
                    .getBytesValue().toByteArray();
            keys.put(id, StationKey.published(station, id, publicKey, encryptionKey));
        } else if (pattern.equals(KourierPattern.STATION_CAPABILITY.id())) {
            KourierPattern p = KourierPattern.STATION_CAPABILITY;
            Set<UUID> moves = new HashSet<>();
            for (PublicId move : fields.get(p.indexOf("Admissible moves")).getPublicIdset().getPublicIdsList()) {
                moves.add(Ids.uuid(move));
            }
            capabilities.add(new Capability(station,
                    Ids.uuid(fields.get(p.indexOf("Handled topic")).getPublicId()), moves,
                    fields.get(p.indexOf("Match priority")).getLong().getValue(),
                    fields.get(p.indexOf("Delivery locator")).getStringValue(),
                    fields.get(p.indexOf("Reads content")).getBooleanValue(),
                    fields.get(p.indexOf("Coordinate signature")).getStringValue()));
        }
    }

    @Override
    public Optional<StationKey> key(UUID keySemantic) {
        return Optional.ofNullable(keys.get(keySemantic));
    }

    @Override
    public List<StationKey> readersFor(UUID requestTopic) {
        List<StationKey> readers = new ArrayList<>();
        for (Capability capability : stationsFor(requestTopic)) {
            if (!capability.readsContent()) {
                continue;
            }
            StationKey current = null;
            int number = 1;
            while (keys.containsKey(StationKey.keySemanticId(capability.station(), number))) {
                current = keys.get(StationKey.keySemanticId(capability.station(), number++));
            }
            if (current != null) {
                readers.add(current);
            }
        }
        return readers;
    }

    @Override
    public List<Capability> stationsFor(UUID requestTopic) {
        List<Capability> result = new ArrayList<>();
        for (Capability capability : capabilities) {
            if (subsumption.isKindOf(requestTopic, capability.handledTopic())) {
                result.add(capability);
            }
        }
        result.sort(Comparator.comparingLong(Capability::matchPriority)
                .thenComparing((a, b) -> Arrays.compareUnsigned(Ids.raw(a.station()), Ids.raw(b.station()))));
        return result;
    }
}
