package network.ike.kourier.registry;

import network.ike.kourier.RegistryFile;
import network.ike.kourier.ServiceKey;
import network.ike.kourier.api.CapabilityRegistry.Capability;
import network.ike.kourier.golden.GoldenKouriers;
import network.ike.kourier.keys.ServiceKeyPublication;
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

    private static final UUID TOPIC = GoldenServices.TOPIC;

    @TempDir
    Path folder;

    private Path file() {
        return folder.resolve("services.registry.pb");
    }

    private void writeGolden() {
        RegistryFileWriter.write(file(), GoldenServices.declarations(), GoldenServices.histories(),
                GoldenServices.AUTHOR, GoldenServices.TIME);
    }

    private static List<UUID> services(List<Capability> capabilities) {
        List<UUID> services = new ArrayList<>();
        for (Capability capability : capabilities) {
            services.add(capability.service());
        }
        return services;
    }

    private static List<UUID> goldenServicesInOrder() {
        List<UUID> services = new ArrayList<>();
        for (String name : GoldenServices.names()) {
            services.add(GoldenKouriers.service(name));
        }
        return services;
    }

    @Test
    void aTopicMatchesEveryServiceThatHandlesItInPriorityOrder() throws IOException {
        writeGolden();
        LiveRegistry registry = new LiveRegistry(file(), Subsumptions.equality());

        assertTrue(registry.lastLoadError().isEmpty());
        assertEquals(goldenServicesInOrder(), services(registry.servicesFor(TOPIC)));
        assertEquals(RegistryFile.read(GoldenServices.goldenFile(), Subsumptions.equality()).servicesFor(TOPIC),
                registry.servicesFor(TOPIC));
        assertTrue(registry.servicesFor(GoldenServices.invented("unhandled topic")).isEmpty());
        assertEquals(List.of(GoldenKouriers.key("Golden language service").keySemantic(),
                        GoldenKouriers.key("Golden curator").keySemantic()),
                registry.readersFor(TOPIC).stream().map(ServiceKey::keySemantic).toList());
        assertTrue(registry.key(GoldenKouriers.key("Golden kernel").keySemantic()).isPresent());
        assertTrue(registry.key(GoldenServices.invented("no such key")).isEmpty());
    }

    @Test
    void aBroaderHandledTopicMatchesOnlyThroughTheParentTable() {
        UUID narrow = GoldenServices.invented("narrow topic");
        UUID middle = GoldenServices.invented("middle topic");
        UUID broad = GoldenServices.invented("broad topic");
        UUID unrelated = GoldenServices.invented("unrelated topic");
        UUID narrowService = GoldenServices.invented("narrow service");
        UUID middleService = GoldenServices.invented("middle service");
        UUID broadService = GoldenServices.invented("broad service");
        UUID unrelatedService = GoldenServices.invented("unrelated service");
        List<ServiceDeclaration> declarations = List.of(
                GoldenServices.declaration(narrowService, narrow, 30, true),
                GoldenServices.declaration(middleService, middle, 10, false),
                GoldenServices.declaration(broadService, broad, 20, true),
                GoldenServices.declaration(unrelatedService, unrelated, 1, true));
        Map<UUID, List<ServiceKey>> histories = new LinkedHashMap<>();
        for (ServiceDeclaration declaration : declarations) {
            histories.put(declaration.service(), List.of(GoldenServices.testKey(declaration.service(), 1)));
        }
        RegistryFileWriter.write(file(), declarations, histories, GoldenServices.AUTHOR, GoldenServices.TIME);

        LiveRegistry byTable = new LiveRegistry(file(),
                ParentTableSubsumption.of(Map.of(narrow, middle, middle, broad)));
        assertEquals(List.of(middleService, broadService, narrowService), services(byTable.servicesFor(narrow)));
        assertEquals(List.of(middleService, broadService), services(byTable.servicesFor(middle)));
        assertEquals(List.of(broadService), services(byTable.servicesFor(broad)));
        assertEquals(List.of(unrelatedService), services(byTable.servicesFor(unrelated)));
        assertEquals(List.of(GoldenServices.testKey(broadService, 1).keySemantic(),
                        GoldenServices.testKey(narrowService, 1).keySemantic()),
                byTable.readersFor(narrow).stream().map(ServiceKey::keySemantic).toList());

        LiveRegistry byEquality = new LiveRegistry(file(), Subsumptions.equality());
        assertEquals(List.of(narrowService), services(byEquality.servicesFor(narrow)));
    }

    @Test
    void aServiceAddedToTheFileMatchesOnTheNextCall() {
        writeGolden();
        LiveRegistry registry = new LiveRegistry(file(), Subsumptions.equality());
        assertEquals(5, registry.servicesFor(TOPIC).size());
        assertEquals(1, registry.loads());

        UUID added = GoldenServices.invented("added service");
        List<ServiceDeclaration> declarations = new ArrayList<>(GoldenServices.declarations());
        declarations.add(GoldenServices.declaration(added, TOPIC, 0, true));
        Map<UUID, List<ServiceKey>> histories = new LinkedHashMap<>(GoldenServices.histories());
        histories.put(added, List.of(GoldenServices.testKey(added, 1)));
        RegistryFileWriter.write(file(), declarations, histories, GoldenServices.AUTHOR, GoldenServices.TIME + 1);

        List<UUID> expected = new ArrayList<>();
        expected.add(added);
        expected.addAll(goldenServicesInOrder());
        assertEquals(expected, services(registry.servicesFor(TOPIC)));
        assertEquals(GoldenServices.testKey(added, 1).keySemantic(),
                registry.readersFor(TOPIC).getFirst().keySemantic());
        assertTrue(registry.key(GoldenServices.testKey(added, 1).keySemantic()).isPresent());
        assertTrue(registry.lastLoadError().isEmpty());
        assertEquals(2, registry.loads());
    }

    @Test
    void aReplacementOfTheSameSizeIsNoticed() throws IOException {
        writeGolden();
        LiveRegistry registry = new LiveRegistry(file(), Subsumptions.equality());
        long size = Files.size(file());

        List<ServiceDeclaration> declarations = new ArrayList<>();
        for (ServiceDeclaration declaration : GoldenServices.declarations()) {
            declarations.add(new ServiceDeclaration(declaration.service(), declaration.serviceKind(),
                    declaration.handledTopic(), declaration.admissibleMoves(), declaration.matchPriority(),
                    declaration.deliveryLocator().replace("/in", "/IN"), declaration.readsContent(),
                    declaration.coordinateSignature()));
        }
        RegistryFileWriter.write(file(), declarations, GoldenServices.histories(), GoldenServices.AUTHOR,
                GoldenServices.TIME);

        assertEquals(size, Files.size(file()));
        assertTrue(registry.servicesFor(TOPIC).getFirst().deliveryLocator().endsWith("/IN"));
    }

    @Test
    void anUnchangedFileIsNotLoadedAgain() throws IOException {
        writeGolden();
        LiveRegistry registry = new LiveRegistry(file(), Subsumptions.equality());
        registry.servicesFor(TOPIC);
        registry.readersFor(TOPIC);
        RegistryFileWriter.replace(file(), GoldenServices.goldenFile());
        registry.servicesFor(TOPIC);

        assertEquals(1, registry.loads());
    }

    @Test
    void aCorruptReplacementKeepsTheLastGoodRegistryAndReportsTheError() throws IOException {
        writeGolden();
        LiveRegistry registry = new LiveRegistry(file(), Subsumptions.equality());
        byte[] good = Files.readAllBytes(file());

        RegistryFileWriter.replace(file(), Arrays.copyOf(good, good.length - 7));

        assertEquals(goldenServicesInOrder(), services(registry.servicesFor(TOPIC)));
        assertEquals(2, registry.readersFor(TOPIC).size());
        assertTrue(registry.key(GoldenKouriers.key("Golden kernel").keySemantic()).isPresent());
        assertTrue(registry.lastLoadError().isPresent());
        assertTrue(registry.lastLoadError().orElseThrow().getMessage().contains(file().toString()));
        assertEquals(1, registry.loads());

        Files.delete(file());
        assertEquals(5, registry.servicesFor(TOPIC).size());
        assertTrue(registry.lastLoadError().isPresent());

        RegistryFileWriter.replace(file(), good);
        assertEquals(5, registry.servicesFor(TOPIC).size());
        assertTrue(registry.lastLoadError().isEmpty());
    }

    @Test
    void aRegistryOpenedOnAMissingFileIsEmptyUntilTheFileArrives() {
        LiveRegistry registry = new LiveRegistry(file(), Subsumptions.equality());

        assertTrue(registry.servicesFor(TOPIC).isEmpty());
        assertTrue(registry.key(GoldenKouriers.key("Golden kernel").keySemantic()).isEmpty());
        assertTrue(registry.lastLoadError().isPresent());

        writeGolden();
        assertEquals(5, registry.servicesFor(TOPIC).size());
        assertTrue(registry.lastLoadError().isEmpty());
    }

    @Test
    void afterARotationReadersGetTheNewKeyAndTheOldKeyIsStillFound() {
        writeGolden();
        LiveRegistry registry = new LiveRegistry(file(), Subsumptions.equality());
        UUID language = GoldenKouriers.service("Golden language service");
        ServiceKey oldKey = GoldenKouriers.key("Golden language service");
        byte[] commitHash = new byte[32];
        byte[] oldSignature = oldKey.sign(commitHash);
        assertEquals(oldKey.keySemantic(), registry.readersFor(TOPIC).getFirst().keySemantic());

        ServiceKey newKey = GoldenServices.testKey(language, 2);
        Map<UUID, List<ServiceKey>> histories = new LinkedHashMap<>(GoldenServices.histories());
        histories.put(language, List.of(oldKey, newKey));
        RegistryFileWriter.write(file(), GoldenServices.declarations(), histories, GoldenServices.AUTHOR,
                GoldenServices.TIME + 1);

        List<ServiceKey> readers = registry.readersFor(TOPIC);
        assertEquals(List.of(newKey.keySemantic(), GoldenKouriers.key("Golden curator").keySemantic()),
                readers.stream().map(ServiceKey::keySemantic).toList());
        assertArrayEquals(newKey.encryptionPublicKey(), readers.getFirst().encryptionPublicKey());
        assertEquals(newKey.keySemantic(), registry.currentKey(language).orElseThrow().keySemantic());
        ServiceKey found = registry.key(oldKey.keySemantic()).orElseThrow();
        assertArrayEquals(oldKey.publicKey(), found.publicKey());
        assertTrue(found.verify(commitHash, oldSignature));
        assertFalse(registry.key(newKey.keySemantic()).orElseThrow().verify(commitHash, oldSignature));
        assertTrue(registry.lastLoadError().isEmpty());
    }

    @Test
    void twoUnreplacedKeysForOneServiceAreReportedAndNotLoaded() throws IOException {
        writeGolden();
        LiveRegistry registry = new LiveRegistry(file(), Subsumptions.equality());
        UUID language = GoldenKouriers.service("Golden language service");
        ServiceKey second = GoldenServices.testKey(language, 2);
        ByteArrayOutputStream twoKeys = new ByteArrayOutputStream();
        twoKeys.write(Files.readAllBytes(file()));
        twoKeys.write(ServiceKeyPublication.bytes(ServiceKeyPublication.messages(List.of(second),
                GoldenServices.AUTHOR, GoldenServices.TIME + 1)));

        RegistryFileWriter.replace(file(), twoKeys.toByteArray());

        String error = registry.lastLoadError().orElseThrow().getMessage();
        assertTrue(error.contains("two unreplaced keys"), error);
        assertTrue(error.contains(language.toString()), error);
        assertEquals(GoldenKouriers.key("Golden language service").keySemantic(),
                registry.readersFor(TOPIC).getFirst().keySemantic());
        assertTrue(registry.key(second.keySemantic()).isEmpty());

        LiveRegistry opened = new LiveRegistry(file(), Subsumptions.equality());
        assertTrue(opened.lastLoadError().isPresent());
        assertTrue(opened.servicesFor(TOPIC).isEmpty());
    }
}
