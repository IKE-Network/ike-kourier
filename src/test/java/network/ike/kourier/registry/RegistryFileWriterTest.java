package network.ike.kourier.registry;

import network.ike.kourier.KourierException;
import network.ike.kourier.RegistryFile;
import network.ike.kourier.StationKey;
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
    void theGoldenStationsWriteTheGoldenFileByteForByte() throws IOException {
        byte[] written = RegistryFileWriter.bytes(GoldenStations.declarations(), GoldenStations.histories(),
                GoldenStations.AUTHOR, GoldenStations.TIME);

        assertArrayEquals(GoldenStations.goldenFile(), written);
    }

    @Test
    void theWrittenFileGivesTheGoldenMatchesReadersAndKeys() throws IOException {
        Path file = folder.resolve("stations.registry.pb");
        RegistryFileWriter.write(file, GoldenStations.declarations(), GoldenStations.histories(),
                GoldenStations.AUTHOR, GoldenStations.TIME);
        RegistryFile written = RegistryFile.read(Files.readAllBytes(file), Subsumptions.equality());
        RegistryFile golden = RegistryFile.read(GoldenStations.goldenFile(), Subsumptions.equality());

        assertEquals(golden.stationsFor(GoldenStations.TOPIC), written.stationsFor(GoldenStations.TOPIC));
        assertEquals(5, written.stationsFor(GoldenStations.TOPIC).size());
        List<StationKey> goldenReaders = golden.readersFor(GoldenStations.TOPIC);
        List<StationKey> writtenReaders = written.readersFor(GoldenStations.TOPIC);
        assertEquals(2, writtenReaders.size());
        assertEquals(goldenReaders.size(), writtenReaders.size());
        for (int i = 0; i < goldenReaders.size(); i++) {
            assertSameKey(goldenReaders.get(i), writtenReaders.get(i));
        }
        for (String name : GoldenStations.names()) {
            UUID keySemantic = GoldenKouriers.key(name).keySemantic();
            assertSameKey(golden.key(keySemantic).orElseThrow(), written.key(keySemantic).orElseThrow());
            assertSameKey(GoldenKouriers.key(name), written.currentKey(GoldenKouriers.station(name)).orElseThrow());
        }
    }

    @Test
    void aWriteLeavesOneFileAndNoPrivateKey() throws IOException {
        Path file = folder.resolve("stations.registry.pb");
        RegistryFileWriter.write(file, GoldenStations.declarations(), GoldenStations.histories(),
                GoldenStations.AUTHOR, GoldenStations.TIME);
        RegistryFileWriter.write(file, GoldenStations.declarations(), GoldenStations.histories(),
                GoldenStations.AUTHOR, GoldenStations.TIME);

        try (Stream<Path> files = Files.list(folder)) {
            assertEquals(List.of(file), files.toList());
        }
        for (StationKey key : RegistryFile.read(Files.readAllBytes(file), Subsumptions.equality())
                .readersFor(GoldenStations.TOPIC)) {
            assertNull(key.privateKey());
            assertNull(key.encryptionPrivateKey());
        }
    }

    @Test
    void aStationWithTwoTopicsHasOneConceptAndTwoCapabilities() {
        UUID station = GoldenStations.invented("two-topic station");
        UUID other = GoldenStations.invented("other topic");
        List<StationDeclaration> declarations = List.of(
                GoldenStations.declaration(station, GoldenStations.TOPIC, 1, true),
                GoldenStations.declaration(station, other, 2, false));
        byte[] bytes = RegistryFileWriter.bytes(declarations, Map.of(station,
                List.of(GoldenStations.testKey(station, 1))), GoldenStations.AUTHOR, GoldenStations.TIME);
        RegistryFile registry = RegistryFile.read(bytes, Subsumptions.equality());

        assertEquals(1, registry.stationsFor(GoldenStations.TOPIC).size());
        assertEquals(1, registry.stationsFor(other).size());
        assertEquals(1, registry.readersFor(GoldenStations.TOPIC).size());
        assertTrue(registry.readersFor(other).isEmpty());
        assertEquals(1, RegistryFileWriter.messages(declarations, Map.of(station,
                        List.of(GoldenStations.testKey(station, 1))), GoldenStations.AUTHOR, GoldenStations.TIME)
                .stream().filter(message -> message.hasConceptChronology()).count());
    }

    @Test
    void aDeclarationWithNoKeyOrAnotherStationsKeyIsRefused() {
        UUID station = GoldenStations.invented("keyless station");
        List<StationDeclaration> declarations = new ArrayList<>(GoldenStations.declarations());
        declarations.add(GoldenStations.declaration(station, GoldenStations.TOPIC, 9, false));

        assertThrows(KourierException.class, () -> RegistryFileWriter.bytes(declarations,
                GoldenStations.histories(), GoldenStations.AUTHOR, GoldenStations.TIME));

        Map<UUID, List<StationKey>> wrongKey = new LinkedHashMap<>(GoldenStations.histories());
        wrongKey.put(station, List.of(GoldenKouriers.key("Golden kernel")));
        assertThrows(KourierException.class, () -> RegistryFileWriter.bytes(declarations, wrongKey,
                GoldenStations.AUTHOR, GoldenStations.TIME));

        declarations.add(GoldenStations.declaration(station, GoldenStations.TOPIC, 10, true));
        Map<UUID, List<StationKey>> histories = new LinkedHashMap<>(GoldenStations.histories());
        histories.put(station, List.of(GoldenStations.testKey(station, 1)));
        assertThrows(KourierException.class, () -> RegistryFileWriter.bytes(declarations, histories,
                GoldenStations.AUTHOR, GoldenStations.TIME));
    }

    @Test
    void aFailedWriteLeavesTheOldFileAndNoTemporaryFile() throws IOException {
        Path file = folder.resolve("stations.registry.pb");
        Files.createDirectory(file);
        Files.writeString(file.resolve("kept"), "kept");

        assertThrows(KourierException.class, () -> RegistryFileWriter.replace(file, new byte[] {1, 2, 3}));

        assertTrue(Files.isDirectory(file));
        try (Stream<Path> files = Files.list(folder)) {
            assertEquals(List.of(file), files.toList());
        }
        assertFalse(Files.exists(folder.resolve(".stations.registry.pb.part")));
    }

    private static void assertSameKey(StationKey expected, StationKey actual) {
        assertEquals(expected.station(), actual.station());
        assertEquals(expected.keySemantic(), actual.keySemantic());
        assertArrayEquals(expected.publicKey(), actual.publicKey());
        assertArrayEquals(expected.encryptionPublicKey(), actual.encryptionPublicKey());
    }
}
