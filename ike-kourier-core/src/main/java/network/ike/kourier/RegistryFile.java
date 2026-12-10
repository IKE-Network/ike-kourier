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
 * A service registry read from a file of length-delimited {@code TinkarMsg} messages: service
 * concepts, Service key semantics and Service capability semantics.
 *
 * <p>The file is a station's trust anchor in v0. The owner places it on each station, and it is not
 * sealed. A key it does not list verifies nothing.
 */
public final class RegistryFile implements CapabilityRegistry {

    private final Map<UUID, ServiceKey> keys = new LinkedHashMap<>();
    private final Set<UUID> replacedKeys = new HashSet<>();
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
        UUID service = Ids.uuid(semantic.getReferencedComponentPublicId());
        List<Field> fields = semantic.getSemanticVersions(semantic.getSemanticVersionsCount() - 1).getFieldsList();
        if (pattern.equals(KourierPattern.SERVICE_KEY.id())) {
            UUID id = Ids.uuid(semantic.getPublicId());
            byte[] publicKey = fields.get(KourierPattern.SERVICE_KEY.indexOf("Public key")).getBytesValue()
                    .toByteArray();
            byte[] encryptionKey = fields.get(KourierPattern.SERVICE_KEY.indexOf("Encryption public key"))
                    .getBytesValue().toByteArray();
            keys.put(id, ServiceKey.published(service, id, publicKey, encryptionKey));
            for (PublicId prior : fields.get(KourierPattern.SERVICE_KEY.indexOf("Prior service keys"))
                    .getPublicIds().getPublicIdsList()) {
                replacedKeys.add(Ids.uuid(prior));
            }
        } else if (pattern.equals(KourierPattern.SERVICE_CAPABILITY.id())) {
            KourierPattern p = KourierPattern.SERVICE_CAPABILITY;
            Set<UUID> moves = new HashSet<>();
            for (PublicId move : fields.get(p.indexOf("Admissible moves")).getPublicIdset().getPublicIdsList()) {
                moves.add(Ids.uuid(move));
            }
            capabilities.add(new Capability(service,
                    Ids.uuid(fields.get(p.indexOf("Handled topic")).getPublicId()), moves,
                    fields.get(p.indexOf("Match priority")).getLong().getValue(),
                    fields.get(p.indexOf("Delivery locator")).getStringValue(),
                    fields.get(p.indexOf("Reads content")).getBooleanValue(),
                    fields.get(p.indexOf("Coordinate signature")).getStringValue()));
        }
    }

    @Override
    public Optional<ServiceKey> key(UUID keySemantic) {
        return Optional.ofNullable(keys.get(keySemantic));
    }

    @Override
    public List<ServiceKey> readersFor(UUID requestTopic) {
        List<ServiceKey> readers = new ArrayList<>();
        for (Capability capability : servicesFor(requestTopic)) {
            if (!capability.readsContent()) {
                continue;
            }
            currentKey(capability.service()).ifPresent(readers::add);
        }
        return readers;
    }

    /**
     * The current key of a service: the one key of that service in this registry that no other
     * key names in its Prior service keys field. Keys that were replaced may be absent from the
     * registry.
     *
     * @param service the service concept's UUID
     * @return the current key, or empty when the registry has no key for the service
     * @throws KourierException if two keys of the service are both unreplaced, because the
     *                          registry then does not say which is current
     */
    public Optional<ServiceKey> currentKey(UUID service) {
        ServiceKey current = null;
        for (ServiceKey key : keys.values()) {
            if (!key.service().equals(service) || replacedKeys.contains(key.keySemantic())) {
                continue;
            }
            if (current != null) {
                throw new KourierException("The registry has two unreplaced keys for service " + service
                        + ": " + current.keySemantic() + " and " + key.keySemantic() + ".");
            }
            current = key;
        }
        return Optional.ofNullable(current);
    }

    @Override
    public List<Capability> servicesFor(UUID requestTopic) {
        List<Capability> result = new ArrayList<>();
        for (Capability capability : capabilities) {
            if (subsumption.isKindOf(requestTopic, capability.handledTopic())) {
                result.add(capability);
            }
        }
        result.sort(Comparator.comparingLong(Capability::matchPriority)
                .thenComparing((a, b) -> Arrays.compareUnsigned(Ids.raw(a.service()), Ids.raw(b.service()))));
        return result;
    }
}
