package network.ike.kourier.registry;

import network.ike.kourier.RegistryFile;
import network.ike.kourier.StationKey;
import network.ike.kourier.api.CapabilityRegistry.Capability;
import network.ike.kourier.golden.GoldenKouriers;
import network.ike.kourier.keys.StationKeyPublication;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The live registry over a registry file that is replaced while the registry is in use. */
class LiveRegistryTest {

    private static final UUID TOPIC = GoldenStations.TOPIC;

    @TempDir
    Path folder;

    private Path file() {
        return folder.resolve("stations.registry.pb");
    }

    private void writeGolden() {
        RegistryFileWriter.write(file(), GoldenStations.declarations(), GoldenStations.histories(),
                GoldenStations.AUTHOR, GoldenStations.TIME);
    }

    private static List<UUID> stations(List<Capability> capabilities) {
        List<UUID> stations = new ArrayList<>();
        for (Capability capability : capabilities) {
            stations.add(capability.station());
        }
        return stations;
    }

    private static List<UUID> goldenStationsInOrder() {
        List<UUID> stations = new ArrayList<>();
        for (String name : GoldenStations.names()) {
            stations.add(GoldenKouriers.station(name));
        }
        return stations;
    }

    @Test
    void aTopicMatchesEveryStationThatHandlesItInPriorityOrder() throws IOException {
        writeGolden();
        LiveRegistry registry = new LiveRegistry(file(), Subsumptions.equality());

        assertTrue(registry.lastLoadError().isEmpty());
        assertEquals(goldenStationsInOrder(), stations(registry.stationsFor(TOPIC)));
        assertEquals(RegistryFile.read(GoldenStations.goldenFile(), Subsumptions.equality()).stationsFor(TOPIC),
                registry.stationsFor(TOPIC));
        assertTrue(registry.stationsFor(GoldenStations.invented("unhandled topic")).isEmpty());
        assertEquals(List.of(GoldenKouriers.key("Golden language station").keySemantic(),
                        GoldenKouriers.key("Golden curator").keySemantic()),
                registry.readersFor(TOPIC).stream().map(StationKey::keySemantic).toList());
        assertTrue(registry.key(GoldenKouriers.key("Golden kernel").keySemantic()).isPresent());
        assertTrue(registry.key(GoldenStations.invented("no such key")).isEmpty());
    }

    @Test
    void aBroaderHandledTopicMatchesOnlyThroughTheParentTable() {
        UUID narrow = GoldenStations.invented("narrow topic");
        UUID middle = GoldenStations.invented("middle topic");
        UUID broad = GoldenStations.invented("broad topic");
        UUID unrelated = GoldenStations.invented("unrelated topic");
        UUID narrowStation = GoldenStations.invented("narrow station");
        UUID middleStation = GoldenStations.invented("middle station");
        UUID broadStation = GoldenStations.invented("broad station");
        UUID unrelatedStation = GoldenStations.invented("unrelated station");
        List<StationDeclaration> declarations = List.of(
                GoldenStations.declaration(narrowStation, narrow, 30, true),
                GoldenStations.declaration(middleStation, middle, 10, false),
                GoldenStations.declaration(broadStation, broad, 20, true),
                GoldenStations.declaration(unrelatedStation, unrelated, 1, true));
        Map<UUID, List<StationKey>> histories = new LinkedHashMap<>();
        for (StationDeclaration declaration : declarations) {
            histories.put(declaration.station(), List.of(GoldenStations.testKey(declaration.station(), 1)));
        }
        RegistryFileWriter.write(file(), declarations, histories, GoldenStations.AUTHOR, GoldenStations.TIME);

        LiveRegistry byTable = new LiveRegistry(file(),
                ParentTableSubsumption.of(Map.of(narrow, middle, middle, broad)));
        assertEquals(List.of(middleStation, broadStation, narrowStation), stations(byTable.stationsFor(narrow)));
        assertEquals(List.of(middleStation, broadStation), stations(byTable.stationsFor(middle)));
        assertEquals(List.of(broadStation), stations(byTable.stationsFor(broad)));
        assertEquals(List.of(unrelatedStation), stations(byTable.stationsFor(unrelated)));
        assertEquals(List.of(GoldenStations.testKey(broadStation, 1).keySemantic(),
                        GoldenStations.testKey(narrowStation, 1).keySemantic()),
                byTable.readersFor(narrow).stream().map(StationKey::keySemantic).toList());

        LiveRegistry byEquality = new LiveRegistry(file(), Subsumptions.equality());
        assertEquals(List.of(narrowStation), stations(byEquality.stationsFor(narrow)));
    }

    @Test
    void aStationAddedToTheFileMatchesOnTheNextCall() {
        writeGolden();
        LiveRegistry registry = new LiveRegistry(file(), Subsumptions.equality());
        assertEquals(5, registry.stationsFor(TOPIC).size());
        assertEquals(1, registry.loads());

        UUID added = GoldenStations.invented("added station");
        List<StationDeclaration> declarations = new ArrayList<>(GoldenStations.declarations());
        declarations.add(GoldenStations.declaration(added, TOPIC, 0, true));
        Map<UUID, List<StationKey>> histories = new LinkedHashMap<>(GoldenStations.histories());
        histories.put(added, List.of(GoldenStations.testKey(added, 1)));
        RegistryFileWriter.write(file(), declarations, histories, GoldenStations.AUTHOR, GoldenStations.TIME + 1);

        List<UUID> expected = new ArrayList<>();
        expected.add(added);
        expected.addAll(goldenStationsInOrder());
        assertEquals(expected, stations(registry.stationsFor(TOPIC)));
        assertEquals(GoldenStations.testKey(added, 1).keySemantic(),
                registry.readersFor(TOPIC).getFirst().keySemantic());
        assertTrue(registry.key(GoldenStations.testKey(added, 1).keySemantic()).isPresent());
        assertTrue(registry.lastLoadError().isEmpty());
        assertEquals(2, registry.loads());
    }

    @Test
    void aReplacementOfTheSameSizeIsNoticed() throws IOException {
        writeGolden();
        LiveRegistry registry = new LiveRegistry(file(), Subsumptions.equality());
        long size = Files.size(file());

        List<StationDeclaration> declarations = new ArrayList<>();
        for (StationDeclaration declaration : GoldenStations.declarations()) {
            declarations.add(new StationDeclaration(declaration.station(), declaration.stationKind(),
                    declaration.handledTopic(), declaration.admissibleMoves(), declaration.matchPriority(),
                    declaration.deliveryLocator().replace("/in", "/IN"), declaration.readsContent(),
                    declaration.coordinateSignature()));
        }
        RegistryFileWriter.write(file(), declarations, GoldenStations.histories(), GoldenStations.AUTHOR,
                GoldenStations.TIME);

        assertEquals(size, Files.size(file()));
        assertTrue(registry.stationsFor(TOPIC).getFirst().deliveryLocator().endsWith("/IN"));
    }

    @Test
    void anUnchangedFileIsNotLoadedAgain() throws IOException {
        writeGolden();
        LiveRegistry registry = new LiveRegistry(file(), Subsumptions.equality());
        registry.stationsFor(TOPIC);
        registry.readersFor(TOPIC);
        RegistryFileWriter.replace(file(), GoldenStations.goldenFile());
        registry.stationsFor(TOPIC);

        assertEquals(1, registry.loads());
    }

    @Test
    void aCorruptReplacementKeepsTheLastGoodRegistryAndReportsTheError() throws IOException {
        writeGolden();
        LiveRegistry registry = new LiveRegistry(file(), Subsumptions.equality());
        byte[] good = Files.readAllBytes(file());

        RegistryFileWriter.replace(file(), Arrays.copyOf(good, good.length - 7));

        assertEquals(goldenStationsInOrder(), stations(registry.stationsFor(TOPIC)));
        assertEquals(2, registry.readersFor(TOPIC).size());
        assertTrue(registry.key(GoldenKouriers.key("Golden kernel").keySemantic()).isPresent());
        assertTrue(registry.lastLoadError().isPresent());
        assertTrue(registry.lastLoadError().orElseThrow().getMessage().contains(file().toString()));
        assertEquals(1, registry.loads());

        Files.delete(file());
        assertEquals(5, registry.stationsFor(TOPIC).size());
        assertTrue(registry.lastLoadError().isPresent());

        RegistryFileWriter.replace(file(), good);
        assertEquals(5, registry.stationsFor(TOPIC).size());
        assertTrue(registry.lastLoadError().isEmpty());
    }

    @Test
    void aRegistryOpenedOnAMissingFileIsEmptyUntilTheFileArrives() {
        LiveRegistry registry = new LiveRegistry(file(), Subsumptions.equality());

        assertTrue(registry.stationsFor(TOPIC).isEmpty());
        assertTrue(registry.key(GoldenKouriers.key("Golden kernel").keySemantic()).isEmpty());
        assertTrue(registry.lastLoadError().isPresent());

        writeGolden();
        assertEquals(5, registry.stationsFor(TOPIC).size());
        assertTrue(registry.lastLoadError().isEmpty());
    }

    @Test
    void afterARotationReadersGetTheNewKeyAndTheOldKeyIsStillFound() {
        writeGolden();
        LiveRegistry registry = new LiveRegistry(file(), Subsumptions.equality());
        UUID language = GoldenKouriers.station("Golden language station");
        StationKey oldKey = GoldenKouriers.key("Golden language station");
        byte[] commitHash = new byte[32];
        byte[] oldSignature = oldKey.sign(commitHash);
        assertEquals(oldKey.keySemantic(), registry.readersFor(TOPIC).getFirst().keySemantic());

        StationKey newKey = GoldenStations.testKey(language, 2);
        Map<UUID, List<StationKey>> histories = new LinkedHashMap<>(GoldenStations.histories());
        histories.put(language, List.of(oldKey, newKey));
        RegistryFileWriter.write(file(), GoldenStations.declarations(), histories, GoldenStations.AUTHOR,
                GoldenStations.TIME + 1);

        List<StationKey> readers = registry.readersFor(TOPIC);
        assertEquals(List.of(newKey.keySemantic(), GoldenKouriers.key("Golden curator").keySemantic()),
                readers.stream().map(StationKey::keySemantic).toList());
        assertArrayEquals(newKey.encryptionPublicKey(), readers.getFirst().encryptionPublicKey());
        assertEquals(newKey.keySemantic(), registry.currentKey(language).orElseThrow().keySemantic());
        StationKey found = registry.key(oldKey.keySemantic()).orElseThrow();
        assertArrayEquals(oldKey.publicKey(), found.publicKey());
        assertTrue(found.verify(commitHash, oldSignature));
        assertFalse(registry.key(newKey.keySemantic()).orElseThrow().verify(commitHash, oldSignature));
        assertTrue(registry.lastLoadError().isEmpty());
    }

    @Test
    void twoUnreplacedKeysForOneStationAreReportedAndNotLoaded() throws IOException {
        writeGolden();
        LiveRegistry registry = new LiveRegistry(file(), Subsumptions.equality());
        UUID language = GoldenKouriers.station("Golden language station");
        StationKey second = GoldenStations.testKey(language, 2);
        ByteArrayOutputStream twoKeys = new ByteArrayOutputStream();
        twoKeys.write(Files.readAllBytes(file()));
        twoKeys.write(StationKeyPublication.bytes(StationKeyPublication.messages(List.of(second),
                GoldenStations.AUTHOR, GoldenStations.TIME + 1)));

        RegistryFileWriter.replace(file(), twoKeys.toByteArray());

        String error = registry.lastLoadError().orElseThrow().getMessage();
        assertTrue(error.contains("two unreplaced keys"), error);
        assertTrue(error.contains(language.toString()), error);
        assertEquals(GoldenKouriers.key("Golden language station").keySemantic(),
                registry.readersFor(TOPIC).getFirst().keySemantic());
        assertTrue(registry.key(second.keySemantic()).isEmpty());

        LiveRegistry opened = new LiveRegistry(file(), Subsumptions.equality());
        assertTrue(opened.lastLoadError().isPresent());
        assertTrue(opened.stationsFor(TOPIC).isEmpty());
    }
}
