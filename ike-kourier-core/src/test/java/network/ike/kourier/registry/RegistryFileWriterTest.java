package network.ike.kourier.registry;

import network.ike.kourier.KourierException;
import network.ike.kourier.RegistryFile;
import network.ike.kourier.ServiceKey;
import network.ike.kourier.golden.GoldenKouriers;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The registry file writer against the golden registry. */
class RegistryFileWriterTest {

    @TempDir
    Path folder;

    @Test
    void theGoldenServicesWriteTheGoldenFileByteForByte() throws IOException {
        byte[] written = RegistryFileWriter.bytes(GoldenServices.declarations(), GoldenServices.histories(),
                GoldenServices.AUTHOR, GoldenServices.TIME);

        assertArrayEquals(GoldenServices.goldenFile(), written);
    }

    @Test
    void theWrittenFileGivesTheGoldenMatchesReadersAndKeys() throws IOException {
        Path file = folder.resolve("services.registry.pb");
        RegistryFileWriter.write(file, GoldenServices.declarations(), GoldenServices.histories(),
                GoldenServices.AUTHOR, GoldenServices.TIME);
        RegistryFile written = RegistryFile.read(Files.readAllBytes(file), Subsumptions.equality());
        RegistryFile golden = RegistryFile.read(GoldenServices.goldenFile(), Subsumptions.equality());

        assertEquals(golden.servicesFor(GoldenServices.TOPIC), written.servicesFor(GoldenServices.TOPIC));
        assertEquals(5, written.servicesFor(GoldenServices.TOPIC).size());
        List<ServiceKey> goldenReaders = golden.readersFor(GoldenServices.TOPIC);
        List<ServiceKey> writtenReaders = written.readersFor(GoldenServices.TOPIC);
        assertEquals(2, writtenReaders.size());
        assertEquals(goldenReaders.size(), writtenReaders.size());
        for (int i = 0; i < goldenReaders.size(); i++) {
            assertSameKey(goldenReaders.get(i), writtenReaders.get(i));
        }
        for (String name : GoldenServices.names()) {
            UUID keySemantic = GoldenKouriers.key(name).keySemantic();
            assertSameKey(golden.key(keySemantic).orElseThrow(), written.key(keySemantic).orElseThrow());
            assertSameKey(GoldenKouriers.key(name), written.currentKey(GoldenKouriers.service(name)).orElseThrow());
        }
    }

    @Test
    void aWriteLeavesOneFileAndNoPrivateKey() throws IOException {
        Path file = folder.resolve("services.registry.pb");
        RegistryFileWriter.write(file, GoldenServices.declarations(), GoldenServices.histories(),
                GoldenServices.AUTHOR, GoldenServices.TIME);
        RegistryFileWriter.write(file, GoldenServices.declarations(), GoldenServices.histories(),
                GoldenServices.AUTHOR, GoldenServices.TIME);

        try (Stream<Path> files = Files.list(folder)) {
            assertEquals(List.of(file), files.toList());
        }
        for (ServiceKey key : RegistryFile.read(Files.readAllBytes(file), Subsumptions.equality())
                .readersFor(GoldenServices.TOPIC)) {
            assertNull(key.privateKey());
            assertNull(key.encryptionPrivateKey());
        }
    }

    @Test
    void aServiceWithTwoTopicsHasOneConceptAndTwoCapabilities() {
        UUID service = GoldenServices.invented("two-topic service");
        UUID other = GoldenServices.invented("other topic");
        List<ServiceDeclaration> declarations = List.of(
                GoldenServices.declaration(service, GoldenServices.TOPIC, 1, true),
                GoldenServices.declaration(service, other, 2, false));
        byte[] bytes = RegistryFileWriter.bytes(declarations, Map.of(service,
                List.of(GoldenServices.testKey(service, 1))), GoldenServices.AUTHOR, GoldenServices.TIME);
        RegistryFile registry = RegistryFile.read(bytes, Subsumptions.equality());

        assertEquals(1, registry.servicesFor(GoldenServices.TOPIC).size());
        assertEquals(1, registry.servicesFor(other).size());
        assertEquals(1, registry.readersFor(GoldenServices.TOPIC).size());
        assertTrue(registry.readersFor(other).isEmpty());
        assertEquals(1, RegistryFileWriter.messages(declarations, Map.of(service,
                        List.of(GoldenServices.testKey(service, 1))), GoldenServices.AUTHOR, GoldenServices.TIME)
                .stream().filter(message -> message.hasConceptChronology()).count());
    }

    @Test
    void aDeclarationWithNoKeyOrAnotherServicesKeyIsRefused() {
        UUID service = GoldenServices.invented("keyless service");
        List<ServiceDeclaration> declarations = new ArrayList<>(GoldenServices.declarations());
        declarations.add(GoldenServices.declaration(service, GoldenServices.TOPIC, 9, false));

        assertThrows(KourierException.class, () -> RegistryFileWriter.bytes(declarations,
                GoldenServices.histories(), GoldenServices.AUTHOR, GoldenServices.TIME));

        Map<UUID, List<ServiceKey>> wrongKey = new LinkedHashMap<>(GoldenServices.histories());
        wrongKey.put(service, List.of(GoldenKouriers.key("Golden kernel")));
        assertThrows(KourierException.class, () -> RegistryFileWriter.bytes(declarations, wrongKey,
                GoldenServices.AUTHOR, GoldenServices.TIME));

        declarations.add(GoldenServices.declaration(service, GoldenServices.TOPIC, 10, true));
        Map<UUID, List<ServiceKey>> histories = new LinkedHashMap<>(GoldenServices.histories());
        histories.put(service, List.of(GoldenServices.testKey(service, 1)));
        assertThrows(KourierException.class, () -> RegistryFileWriter.bytes(declarations, histories,
                GoldenServices.AUTHOR, GoldenServices.TIME));
    }

    @Test
    void aFailedWriteLeavesTheOldFileAndNoTemporaryFile() throws IOException {
        Path file = folder.resolve("services.registry.pb");
        Files.createDirectory(file);
        Files.writeString(file.resolve("kept"), "kept");

        assertThrows(KourierException.class, () -> RegistryFileWriter.replace(file, new byte[] {1, 2, 3}));

        assertTrue(Files.isDirectory(file));
        try (Stream<Path> files = Files.list(folder)) {
            assertEquals(List.of(file), files.toList());
        }
        assertFalse(Files.exists(folder.resolve(".services.registry.pb.part")));
    }

    private static void assertSameKey(ServiceKey expected, ServiceKey actual) {
        assertEquals(expected.service(), actual.service());
        assertEquals(expected.keySemantic(), actual.keySemantic());
        assertArrayEquals(expected.publicKey(), actual.publicKey());
        assertArrayEquals(expected.encryptionPublicKey(), actual.encryptionPublicKey());
    }
}
