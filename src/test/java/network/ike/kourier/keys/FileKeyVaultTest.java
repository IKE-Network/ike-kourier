package network.ike.kourier.keys;

import dev.ikm.tinkar.schema.SemanticChronology;
import dev.ikm.tinkar.schema.SemanticVersion;
import dev.ikm.tinkar.schema.TinkarMsg;
import network.ike.kourier.Commit;
import network.ike.kourier.CommitBuilder;
import network.ike.kourier.Ids;
import network.ike.kourier.KourierException;
import network.ike.kourier.KourierFile;
import network.ike.kourier.KourierPattern;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.MailKourier;
import network.ike.kourier.RegistryFile;
import network.ike.kourier.StationKey;
import network.ike.kourier.golden.GoldenKouriers;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.KeyFactory;
import java.security.SecureRandom;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercises the file key vault and the publication of its keys: storage and modes, restart,
 * rotation, refusal of a synced folder, and the three outcomes the workstream is done by.
 * Every key is kept in a JUnit temporary folder, outside {@code ike-dev}.
 */
class FileKeyVaultTest {

    private static final UUID NAMESPACE = Ids.t5(Ids.STARTER_SET, "File key vault test stations");
    private static final UUID ADAPTER = Ids.t5(NAMESPACE, "Vault mail adapter");
    private static final UUID READER = Ids.t5(NAMESPACE, "Vault language station");
    private static final UUID CURATOR = Ids.t5(NAMESPACE, "Vault curator");
    private static final UUID POLICY = Ids.t5(NAMESPACE, "Vault turn policy rules");
    private static final UUID TOPIC = KourierTerm.MAIL_TRIAGE.id();
    private static final UUID MODULE = KourierTerm.KOURIER_MODULE.id();
    private static final long PUBLISHED = 1_796_000_000_000L;

    @TempDir
    Path temp;

    private Path keys() {
        return temp.resolve("keys");
    }

    /** A registry of the vault's published keys, with the adapter and the reader handling mail triage. */
    private static RegistryFile registry(FileKeyVault vault) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (UUID station : vault.stations()) {
            out.writeBytes(StationKeyPublication.bytes(
                    StationKeyPublication.messages(vault.history(station), CURATOR, PUBLISHED)));
        }
        out.writeBytes(StationKeyPublication.bytes(List.of(
                capability(ADAPTER, KourierTerm.MAIL_ADAPTER_STATION, 1L, false),
                capability(READER, KourierTerm.LANGUAGE_STATION, 2L, true))));
        return RegistryFile.read(out.toByteArray(), UUID::equals);
    }

    private static TinkarMsg capability(UUID station, KourierTerm kind, long priority, boolean readsContent) {
        KourierPattern pattern = KourierPattern.STATION_CAPABILITY;
        Object[] values = {kind.id(), TOPIC, Set.of(KourierTerm.ASSERT_MOVE.id()), priority,
                "file:/var/kourier/in", readsContent, "development latest"};
        SemanticVersion.Builder version = SemanticVersion.newBuilder().setStampChronologyPublicId(
                Ids.pb(Ids.stamp(Ids.ACTIVE_STATE, PUBLISHED, CURATOR, MODULE, Ids.DEVELOPMENT_PATH)));
        for (int i = 0; i < values.length; i++) {
            version.addFields(CommitBuilder.field(pattern.fields().get(i).type(), values[i]));
        }
        return TinkarMsg.newBuilder().setSemanticChronology(SemanticChronology.newBuilder()
                .setPublicId(Ids.pb(Ids.t5(station, "station-capability|" + TOPIC)))
                .setReferencedComponentPublicId(Ids.pb(station))
                .setPatternForSemanticPublicId(Ids.pb(pattern.id()))
                .addSemanticVersions(version)).build();
    }

    private static Commit launch(StationKey adapterKey, RegistryFile registry) {
        return MailKourier.launch(GoldenKouriers.message(), POLICY, 16L, adapterKey,
                registry.readersFor(TOPIC), new SecureRandom());
    }

    private static String mode(Path path) throws IOException {
        return PosixFilePermissions.toString(Files.getPosixFilePermissions(path));
    }

    private static void assertSameKeys(StationKey expected, StationKey actual) {
        assertEquals(expected.station(), actual.station());
        assertEquals(expected.keySemantic(), actual.keySemantic());
        assertArrayEquals(expected.publicKey(), actual.publicKey());
        assertArrayEquals(expected.encryptionPublicKey(), actual.encryptionPublicKey());
        assertArrayEquals(expected.privateKey().getEncoded(), actual.privateKey().getEncoded());
        assertArrayEquals(expected.encryptionPrivateKey().getEncoded(), actual.encryptionPrivateKey().getEncoded());
    }

    @Test
    void enrollGeneratesKeyOneOnFirstUseAndOnlyThen() {
        FileKeyVault vault = new FileKeyVault(keys());
        StationKey first = vault.enroll(ADAPTER);
        assertEquals(ADAPTER, first.station());
        assertEquals(StationKey.keySemanticId(ADAPTER, 1), first.keySemantic());
        assertNotNull(first.privateKey());
        assertNotNull(first.encryptionPrivateKey());
        assertSameKeys(first, vault.enroll(ADAPTER));
        assertSameKeys(first, vault.stationKey(ADAPTER));
        assertEquals(1, vault.history(ADAPTER).size());
        assertEquals(List.of(ADAPTER), vault.stations());
    }

    @Test
    void stationKeyReturnsBothPrivateHalvesAfterARestart() {
        StationKey first = new FileKeyVault(keys()).enroll(ADAPTER);
        StationKey reopened = new FileKeyVault(keys()).stationKey(ADAPTER);
        assertSameKeys(first, reopened);
        byte[] hash = Ids.digest("SHA-256").digest(new byte[] {1, 2, 3});
        assertTrue(first.verify(hash, reopened.sign(hash)));
    }

    @Test
    void privateKeysArePkcs8FilesOfMode600InFoldersOfMode700() throws Exception {
        FileKeyVault vault = new FileKeyVault(keys());
        vault.enroll(ADAPTER);
        vault.rotate(ADAPTER);
        Path station = keys().resolve(ADAPTER.toString());
        assertEquals("rwx------", mode(keys()));
        assertEquals("rwx------", mode(station));
        Set<String> names = new HashSet<>();
        try (Stream<Path> files = Files.list(station)) {
            for (Path file : files.toList()) {
                names.add(file.getFileName().toString());
                assertEquals("rw-------", mode(file), file.toString());
            }
        }
        assertEquals(Set.of("key-1.signing.pk8", "key-1.encryption.pk8", "key-1.pub",
                "key-2.signing.pk8", "key-2.encryption.pk8", "key-2.pub"), names);
        assertEquals("PKCS#8", KeyFactory.getInstance("Ed25519").generatePrivate(new PKCS8EncodedKeySpec(
                Files.readAllBytes(station.resolve("key-1.signing.pk8")))).getFormat());
        assertEquals("PKCS#8", KeyFactory.getInstance("X25519").generatePrivate(new PKCS8EncodedKeySpec(
                Files.readAllBytes(station.resolve("key-1.encryption.pk8")))).getFormat());
        assertEquals(64, Files.size(station.resolve("key-1.pub")));
        try (Stream<Path> files = Files.list(keys())) {
            for (Path file : files.toList()) {
                assertTrue(mode(file).endsWith("------"), file.toString());
            }
        }
    }

    @Test
    void aStationWithNoKeyIsRefused() {
        FileKeyVault vault = new FileKeyVault(keys());
        assertThrows(KourierException.class, () -> vault.stationKey(ADAPTER));
        assertThrows(KourierException.class, () -> vault.rotate(ADAPTER));
        assertTrue(vault.history(ADAPTER).isEmpty());
        assertTrue(vault.key(StationKey.keySemanticId(ADAPTER, 1)).isEmpty());
        assertTrue(vault.stations().isEmpty());
        assertFalse(Files.exists(keys().resolve(ADAPTER.toString())));
    }

    @Test
    void aFolderUnderIkeDevIsRefusedAndNothingIsCreated() {
        Path ikeDev = Path.of(System.getProperty("user.home"), "ike-dev");
        Path parent = ikeDev.resolve("kourier-keys-refused-" + UUID.randomUUID());
        Path folder = parent.resolve("keys");
        assertFalse(Files.exists(parent));
        KourierException refused = assertThrows(KourierException.class, () -> new FileKeyVault(folder));
        assertTrue(refused.getMessage().contains("ike-dev"), refused.getMessage());
        assertFalse(Files.exists(parent));
        assertThrows(KourierException.class, () -> new FileKeyVault(ikeDev));
        assertThrows(KourierException.class,
                () -> new FileKeyVault(ikeDev.resolve("..").resolve("ike-dev").resolve(parent.getFileName())));
        assertFalse(Files.exists(parent));
    }

    @Test
    void aFolderReachedThroughALinkIntoTheSyncedDirectoryIsRefused() throws IOException {
        Path synced = Files.createDirectory(temp.resolve("synced"));
        Path link = Files.createSymbolicLink(temp.resolve("link"), synced);
        assertThrows(KourierException.class, () -> new FileKeyVault(link.resolve("keys"), synced));
        assertThrows(KourierException.class, () -> new FileKeyVault(synced.resolve("deep/keys"), synced));
        try (Stream<Path> entries = Files.list(synced)) {
            assertEquals(0, entries.count());
        }
        assertNotNull(new FileKeyVault(temp.resolve("beside"), synced).enroll(ADAPTER));
    }

    @Test
    void aFolderOrKeyFileOpenToOtherUsersIsRefused() throws IOException {
        Path open = Files.createDirectory(temp.resolve("open"),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwxr-xr-x")));
        Files.setPosixFilePermissions(open, PosixFilePermissions.fromString("rwxr-xr-x"));
        assertThrows(KourierException.class, () -> new FileKeyVault(open));

        FileKeyVault vault = new FileKeyVault(keys());
        vault.enroll(ADAPTER);
        Path signing = keys().resolve(ADAPTER.toString()).resolve("key-1.signing.pk8");
        Files.setPosixFilePermissions(signing, PosixFilePermissions.fromString("rw-r--r--"));
        KourierException refused = assertThrows(KourierException.class, () -> vault.stationKey(ADAPTER));
        assertTrue(refused.getMessage().contains("mode 600"), refused.getMessage());
    }

    @Test
    void aPrivateKeyThatDoesNotMatchItsPublicKeyIsRefused() throws IOException {
        FileKeyVault vault = new FileKeyVault(keys());
        vault.enroll(ADAPTER);
        vault.enroll(READER);
        Path adapter = keys().resolve(ADAPTER.toString());
        Path reader = keys().resolve(READER.toString());
        Files.copy(reader.resolve("key-1.signing.pk8"), adapter.resolve("key-1.signing.pk8"),
                StandardCopyOption.REPLACE_EXISTING);
        assertThrows(KourierException.class, () -> vault.stationKey(ADAPTER));
        Files.write(reader.resolve("key-1.encryption.pk8"), new byte[] {1, 2, 3});
        assertThrows(KourierException.class, () -> vault.stationKey(READER));
    }

    @Test
    void aKeyWithoutItsPublicFileDoesNotExistAndIsGeneratedAgain() throws IOException {
        FileKeyVault vault = new FileKeyVault(keys());
        StationKey first = vault.enroll(ADAPTER);
        Files.delete(keys().resolve(ADAPTER.toString()).resolve("key-1.pub"));
        assertThrows(KourierException.class, () -> vault.stationKey(ADAPTER));
        StationKey second = vault.enroll(ADAPTER);
        assertEquals(first.keySemantic(), second.keySemantic());
        assertFalse(java.util.Arrays.equals(first.publicKey(), second.publicKey()));
        assertSameKeys(second, vault.stationKey(ADAPTER));
    }

    @Test
    void concurrentEnrollmentsAndRotationsLoseNoKey() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Callable<StationKey>> enrollments = new ArrayList<>();
            for (int i = 0; i < 16; i++) {
                enrollments.add(() -> new FileKeyVault(keys()).enroll(ADAPTER));
            }
            Set<String> publicKeys = new HashSet<>();
            for (Future<StationKey> enrolled : pool.invokeAll(enrollments)) {
                publicKeys.add(java.util.HexFormat.of().formatHex(enrolled.get().publicKey()));
            }
            assertEquals(1, publicKeys.size());

            List<Callable<StationKey>> rotations = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                rotations.add(() -> new FileKeyVault(keys()).rotate(ADAPTER));
            }
            Set<UUID> semantics = new HashSet<>();
            for (Future<StationKey> rotated : pool.invokeAll(rotations)) {
                semantics.add(rotated.get().keySemantic());
            }
            assertEquals(8, semantics.size());
            assertEquals(9, new FileKeyVault(keys()).history(ADAPTER).size());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void thePublishedMessagesHoldPublicKeysOnlyAndNameTheKeyEachReplaces() {
        FileKeyVault vault = new FileKeyVault(keys());
        StationKey one = vault.enroll(ADAPTER);
        StationKey two = vault.rotate(ADAPTER);
        List<StationKey> history = vault.history(ADAPTER);
        List<TinkarMsg> messages = StationKeyPublication.messages(history, CURATOR, PUBLISHED);
        assertEquals(3, messages.size());
        assertTrue(messages.get(0).hasStampChronology());
        KourierPattern pattern = KourierPattern.STATION_KEY;
        int prior = pattern.indexOf("Prior station keys");
        SemanticChronology first = messages.get(1).getSemanticChronology();
        SemanticChronology second = messages.get(2).getSemanticChronology();
        assertEquals(one.keySemantic(), Ids.uuid(first.getPublicId()));
        assertEquals(ADAPTER, Ids.uuid(first.getReferencedComponentPublicId()));
        assertEquals(pattern.id(), Ids.uuid(first.getPatternForSemanticPublicId()));
        assertEquals(0, first.getSemanticVersions(0).getFields(prior).getPublicIds().getPublicIdsCount());
        assertEquals(two.keySemantic(), Ids.uuid(second.getPublicId()));
        assertEquals(List.of(one.keySemantic()), List.of(Ids.uuid(
                second.getSemanticVersions(0).getFields(prior).getPublicIds().getPublicIds(0))));
        assertEquals(List.of(), StationKeyPublication.priorKeys(history, one));
        assertEquals(List.of(one.keySemantic()), StationKeyPublication.priorKeys(history, two));

        String published = java.util.HexFormat.of().formatHex(StationKeyPublication.bytes(messages));
        for (StationKey key : history) {
            assertTrue(published.contains(java.util.HexFormat.of().formatHex(key.publicKey())));
            assertTrue(published.contains(java.util.HexFormat.of().formatHex(key.encryptionPublicKey())));
            assertFalse(published.contains(java.util.HexFormat.of().formatHex(key.privateKey().getEncoded())));
            assertFalse(published.contains(
                    java.util.HexFormat.of().formatHex(key.encryptionPrivateKey().getEncoded())));
            byte[] signing = key.privateKey().getEncoded();
            assertFalse(published.contains(java.util.HexFormat.of().formatHex(
                    java.util.Arrays.copyOfRange(signing, signing.length - 32, signing.length))));
            byte[] encryption = key.encryptionPrivateKey().getEncoded();
            assertFalse(published.contains(java.util.HexFormat.of().formatHex(
                    java.util.Arrays.copyOfRange(encryption, encryption.length - 32, encryption.length))));
        }
        assertThrows(KourierException.class, () -> StationKeyPublication.messages(List.of(), CURATOR, PUBLISHED));
        assertThrows(KourierException.class,
                () -> StationKeyPublication.priorKeys(history, StationKey.generate(READER, 1)));
    }

    @Test
    void aCommitSealedWithAVaultKeyVerifiesAgainstARegistryOfThePublishedMessages() {
        FileKeyVault vault = new FileKeyVault(keys());
        vault.enroll(ADAPTER);
        vault.enroll(READER);
        RegistryFile registry = registry(vault);
        StationKey published = registry.key(StationKey.keySemanticId(ADAPTER, 1)).orElseThrow();
        assertEquals(null, published.privateKey());
        assertEquals(null, published.encryptionPrivateKey());

        Commit launch = launch(vault.stationKey(ADAPTER), registry);
        assertEquals(launch.kourier(), KourierFile.verify(List.of(launch), registry));
        assertEquals(launch.kourier(),
                KourierFile.verify(KourierFile.read(KourierFile.bytes(List.of(launch))), registry));

        FileKeyVault other = new FileKeyVault(temp.resolve("other-keys"));
        other.enroll(ADAPTER);
        Commit forged = launch(other.stationKey(ADAPTER), registry);
        assertThrows(KourierException.class, () -> KourierFile.verify(List.of(forged), registry));
    }

    @Test
    void aGrantToThePublishedEncryptionKeyOpensAfterTheVaultIsReopened() {
        FileKeyVault vault = new FileKeyVault(keys());
        vault.enroll(ADAPTER);
        vault.enroll(READER);
        RegistryFile registry = registry(vault);
        assertEquals(List.of(StationKey.keySemanticId(READER, 1)),
                registry.readersFor(TOPIC).stream().map(StationKey::keySemantic).toList());
        List<Commit> commits = List.of(launch(vault.stationKey(ADAPTER), registry));

        FileKeyVault reopened = new FileKeyVault(keys());
        assertArrayEquals(GoldenKouriers.message().messageContent(),
                MailKourier.messageContent(commits, reopened.stationKey(READER)));
        assertThrows(KourierException.class,
                () -> MailKourier.messageContent(commits, reopened.stationKey(ADAPTER)));
    }

    @Test
    void afterARotationOldSignaturesVerifyAndOldGrantsOpen() {
        FileKeyVault vault = new FileKeyVault(keys());
        StationKey adapterOne = vault.enroll(ADAPTER);
        StationKey readerOne = vault.enroll(READER);
        Commit launch = launch(adapterOne, registry(vault));
        UUID kourier = launch.kourier();
        long time = launch.time();

        StationKey adapterTwo = vault.rotate(ADAPTER);
        StationKey readerTwo = vault.rotate(READER);
        assertEquals(StationKey.keySemanticId(ADAPTER, 2), adapterTwo.keySemantic());
        assertEquals(StationKey.keySemanticId(READER, 2), readerTwo.keySemantic());
        assertFalse(java.util.Arrays.equals(adapterOne.publicKey(), adapterTwo.publicKey()));
        assertFalse(java.util.Arrays.equals(readerOne.encryptionPublicKey(), readerTwo.encryptionPublicKey()));

        FileKeyVault reopened = new FileKeyVault(keys());
        assertSameKeys(adapterTwo, reopened.stationKey(ADAPTER));
        assertSameKeys(readerTwo, reopened.stationKey(READER));
        assertSameKeys(adapterOne, reopened.key(adapterOne.keySemantic()).orElseThrow());
        assertSameKeys(readerOne, reopened.key(readerOne.keySemantic()).orElseThrow());
        assertEquals(2, reopened.history(READER).size());

        // The adapter announces its new key in a commit sealed with the old one, then seals with the new one.
        Commit announced = StationKeyPublication.write(
                new CommitBuilder(kourier, ADAPTER, MODULE, time + 1, List.of(launch)), adapterTwo,
                StationKeyPublication.priorKeys(reopened.history(ADAPTER), adapterTwo))
                .seal(reopened.key(adapterOne.keySemantic()).orElseThrow());
        Commit resealed = new CommitBuilder(kourier, ADAPTER, MODULE, time + 2, List.of(announced))
                .semantic(MailKourier.singleton(kourier, "mail-reply-state"), KourierPattern.MAIL_REPLY_STATE,
                        MailKourier.singleton(kourier, "mail-message"), true, "")
                .seal(reopened.stationKey(ADAPTER));
        List<Commit> commits = List.of(launch, announced, resealed);
        assertEquals(adapterOne.keySemantic(), announced.signingKey());
        assertEquals(adapterTwo.keySemantic(), resealed.signingKey());

        RegistryFile rotated = registry(reopened);
        assertEquals(kourier, KourierFile.verify(commits, rotated));
        assertEquals(kourier, KourierFile.verify(List.of(launch), rotated));
        assertEquals(List.of(readerTwo.keySemantic()),
                rotated.readersFor(TOPIC).stream().map(StationKey::keySemantic).toList());

        // The grant of the launch commit was made to the reader's first key: only that key opens it.
        assertArrayEquals(GoldenKouriers.message().messageContent(),
                MailKourier.messageContent(commits, reopened.key(readerOne.keySemantic()).orElseThrow()));
        assertThrows(KourierException.class,
                () -> MailKourier.messageContent(commits, reopened.stationKey(READER)));

        // A launch after the rotation is granted to the reader's second key and sealed with the adapter's.
        Commit later = launch(reopened.stationKey(ADAPTER), rotated);
        assertEquals(adapterTwo.keySemantic(), later.signingKey());
        assertEquals(later.kourier(), KourierFile.verify(List.of(later), rotated));
        assertArrayEquals(GoldenKouriers.message().messageContent(),
                MailKourier.messageContent(List.of(later), reopened.stationKey(READER)));
    }
}
