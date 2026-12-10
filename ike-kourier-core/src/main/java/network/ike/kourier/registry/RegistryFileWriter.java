package network.ike.kourier.registry;

import dev.ikm.tinkar.schema.ConceptChronology;
import dev.ikm.tinkar.schema.ConceptVersion;
import dev.ikm.tinkar.schema.PublicId;
import dev.ikm.tinkar.schema.SemanticChronology;
import dev.ikm.tinkar.schema.SemanticVersion;
import dev.ikm.tinkar.schema.TinkarMsg;
import network.ike.kourier.CommitBuilder;
import network.ike.kourier.Ids;
import network.ike.kourier.KourierException;
import network.ike.kourier.KourierPattern;
import network.ike.kourier.ServiceKey;
import network.ike.kourier.api.KourierTransport;
import network.ike.kourier.keys.ServiceKeyPublication;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Writes registry files: for each service its concept, a Service key semantic for each key in
 * its history, and a Service capability semantic for each topic it is declared to handle, all
 * with one STAMP.
 *
 * <p>Only public keys are written. A file is written to a temporary name beside its final name
 * and renamed, so a reader never sees part of one. A {@link LiveRegistry} over the file loads
 * the new registry at its next use.
 */
public final class RegistryFileWriter {

    private RegistryFileWriter() {
    }

    /**
     * The messages of a registry file. The STAMP comes first, active, in the Kourier module, on
     * the development path. Then, for each service in the order its first declaration appears:
     * the service concept, its Service key semantics oldest first, each naming the key before
     * it as the one it replaces, and its Service capability semantics in declaration order. A
     * service with a key history and no declaration follows the declared services, with its
     * concept and keys: the station trusts its seals and gives it no kouriers.
     *
     * @param declarations what each service handles
     * @param keyHistories each service's keys, oldest first, by service concept UUID
     * @param author       the concept UUID of who publishes the registry, such as the curator
     *                     service
     * @param time         the publication time in epoch milliseconds
     * @return the messages, in file order; empty when there is no service
     * @throws KourierException if a declared service has no key history, a history is empty or
     *                          holds another service's key, or a service is declared twice for
     *                          one topic
     */
    public static List<TinkarMsg> messages(List<ServiceDeclaration> declarations,
                                           Map<UUID, List<ServiceKey>> keyHistories, UUID author, long time) {
        Map<UUID, List<ServiceDeclaration>> byService = new LinkedHashMap<>();
        for (ServiceDeclaration declaration : declarations) {
            List<ServiceDeclaration> ofService = byService.computeIfAbsent(declaration.service(),
                    key -> new ArrayList<>());
            for (ServiceDeclaration earlier : ofService) {
                if (earlier.handledTopic().equals(declaration.handledTopic())) {
                    throw new KourierException("Service " + declaration.service() + " is declared twice for topic "
                            + declaration.handledTopic() + ".");
                }
            }
            ofService.add(declaration);
        }
        for (UUID service : keyHistories.keySet()) {
            byService.computeIfAbsent(service, key -> new ArrayList<>());
        }
        List<TinkarMsg> messages = new ArrayList<>();
        for (Map.Entry<UUID, List<ServiceDeclaration>> entry : byService.entrySet()) {
            UUID service = entry.getKey();
            List<ServiceKey> history = keyHistories.get(service);
            if (history == null || history.isEmpty()) {
                throw new KourierException("Service " + service + " is declared with no key.");
            }
            for (ServiceKey key : history) {
                if (!key.service().equals(service)) {
                    throw new KourierException("The key history of service " + service + " holds key "
                            + key.keySemantic() + " of service " + key.service() + ".");
                }
            }
            List<TinkarMsg> published = ServiceKeyPublication.messages(history, author, time);
            TinkarMsg stamp = published.getFirst();
            if (messages.isEmpty()) {
                messages.add(stamp);
            }
            PublicId stampId = stamp.getStampChronology().getPublicId();
            messages.add(TinkarMsg.newBuilder().setConceptChronology(ConceptChronology.newBuilder()
                    .setPublicId(Ids.pb(service))
                    .addConceptVersions(ConceptVersion.newBuilder()
                            .setStampChronologyPublicId(stampId))).build());
            messages.addAll(published.subList(1, published.size()));
            for (ServiceDeclaration declaration : entry.getValue()) {
                messages.add(capability(stampId, declaration));
            }
        }
        return messages;
    }

    /**
     * The bytes of a registry file: the {@link #messages messages}, each length-delimited.
     *
     * @param declarations what each service handles
     * @param keyHistories each service's keys, oldest first, by service concept UUID
     * @param author       the concept UUID of who publishes the registry
     * @param time         the publication time in epoch milliseconds
     * @return the file's bytes
     * @throws KourierException as {@link #messages messages} does
     */
    public static byte[] bytes(List<ServiceDeclaration> declarations, Map<UUID, List<ServiceKey>> keyHistories,
                               UUID author, long time) {
        return ServiceKeyPublication.bytes(messages(declarations, keyHistories, author, time));
    }

    /**
     * Writes a registry file, replacing the one there: the bytes go to a temporary name in the
     * same folder, are forced to disk, and the temporary file is renamed atomically to the
     * final name.
     *
     * @param file         the registry file
     * @param declarations what each service handles
     * @param keyHistories each service's keys, oldest first, by service concept UUID
     * @param author       the concept UUID of who publishes the registry
     * @param time         the publication time in epoch milliseconds
     * @throws KourierException as {@link #messages messages} does, or if the file cannot be
     *                          written; the file there before is then unchanged
     */
    public static void write(Path file, List<ServiceDeclaration> declarations,
                             Map<UUID, List<ServiceKey>> keyHistories, UUID author, long time) {
        replace(file, bytes(declarations, keyHistories, author, time));
    }

    /**
     * Replaces a registry file with given bytes: written to a temporary name in the same
     * folder, forced to disk, then renamed atomically to the final name. The bytes are not
     * checked.
     *
     * @param file  the registry file
     * @param bytes the new file's bytes
     * @throws KourierException if the file cannot be written; the file there before is then
     *                          unchanged and no temporary file is left
     */
    public static void replace(Path file, byte[] bytes) {
        Path absolute = file.toAbsolutePath();
        Path temporary = absolute.resolveSibling(KourierTransport.temporaryName(absolute.getFileName().toString()));
        try {
            try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) {
                    channel.write(buffer);
                }
                channel.force(true);
            }
            Files.move(temporary, absolute, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException suppressed) {
                e.addSuppressed(suppressed);
            }
            throw new KourierException("The registry file " + absolute + " could not be written.", e);
        }
    }

    private static TinkarMsg capability(PublicId stampId, ServiceDeclaration declaration) {
        KourierPattern pattern = KourierPattern.SERVICE_CAPABILITY;
        Object[] values = new Object[pattern.fields().size()];
        values[pattern.indexOf("Service kind")] = declaration.serviceKind();
        values[pattern.indexOf("Handled topic")] = declaration.handledTopic();
        values[pattern.indexOf("Admissible moves")] = declaration.admissibleMoves();
        values[pattern.indexOf("Match priority")] = declaration.matchPriority();
        values[pattern.indexOf("Delivery locator")] = declaration.deliveryLocator();
        values[pattern.indexOf("Reads content")] = declaration.readsContent();
        values[pattern.indexOf("Coordinate signature")] = declaration.coordinateSignature();
        SemanticVersion.Builder version = SemanticVersion.newBuilder().setStampChronologyPublicId(stampId);
        for (int i = 0; i < values.length; i++) {
            version.addFields(CommitBuilder.field(pattern.fields().get(i).type(), values[i]));
        }
        return TinkarMsg.newBuilder().setSemanticChronology(SemanticChronology.newBuilder()
                .setPublicId(Ids.pb(declaration.capabilitySemantic()))
                .setReferencedComponentPublicId(Ids.pb(declaration.service()))
                .setPatternForSemanticPublicId(Ids.pb(pattern.id()))
                .addSemanticVersions(version)).build();
    }
}
