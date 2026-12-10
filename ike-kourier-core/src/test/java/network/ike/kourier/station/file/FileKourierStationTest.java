package network.ike.kourier.station.file;

import com.google.protobuf.ByteString;
import dev.ikm.tinkar.schema.Field;
import dev.ikm.tinkar.schema.SemanticChronology;
import dev.ikm.tinkar.schema.SemanticVersion;
import network.ike.kourier.Commit;
import network.ike.kourier.CommitBuilder;
import network.ike.kourier.KourierException;
import network.ike.kourier.KourierFile;
import network.ike.kourier.KourierPattern;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.MailKourier;
import network.ike.kourier.RegistryFile;
import network.ike.kourier.ServiceKey;
import network.ike.kourier.api.KourierStation.Receipt;
import network.ike.kourier.api.KourierTransport;
import network.ike.kourier.golden.GoldenKouriers;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercises the file-based station on the golden kouriers: delivery in any order (D8), duplicates
 * (D3), refusal with the store unchanged (D4), write then rename (D6), the hop budget (D9),
 * reopening, listeners and concurrent deliveries.
 */
class FileKourierStationTest {

    private static RegistryFile registry;
    private static byte[] fresh;
    private static byte[] midRound;
    private static byte[] settled;
    private static UUID kourier;

    @BeforeAll
    static void readTheGoldenFiles() throws IOException {
        Path golden = Path.of("golden");
        registry = RegistryFile.read(Files.readAllBytes(golden.resolve("services.registry.pb")), UUID::equals);
        fresh = Files.readAllBytes(golden.resolve("mail-fresh.kourier.pb"));
        midRound = Files.readAllBytes(golden.resolve("mail-mid-round.kourier.pb"));
        settled = Files.readAllBytes(golden.resolve("mail-settled.kourier.pb"));
        kourier = KourierFile.read(fresh).getFirst().kourier();
    }

    /** Every entry of a folder and its subfolders, by relative path, with file bytes. */
    private static Map<String, byte[]> snapshot(Path folder) throws IOException {
        Map<String, byte[]> result = new TreeMap<>();
        try (Stream<Path> paths = Files.walk(folder)) {
            for (Path path : paths.toList()) {
                result.put(folder.relativize(path).toString(),
                        Files.isRegularFile(path) ? Files.readAllBytes(path) : new byte[0]);
            }
        }
        return result;
    }

    private static void assertSameSnapshot(Map<String, byte[]> before, Map<String, byte[]> after) {
        assertEquals(before.keySet(), after.keySet());
        for (Map.Entry<String, byte[]> entry : before.entrySet()) {
            assertArrayEquals(entry.getValue(), after.get(entry.getKey()), entry.getKey());
        }
    }

    /** The names directly inside a folder. */
    private static List<String> names(Path folder) throws IOException {
        try (Stream<Path> paths = Files.list(folder)) {
            return paths.map(path -> path.getFileName().toString()).sorted().toList();
        }
    }

    /** The state files of a station's folder: every regular file directly inside it. */
    private static List<Path> stateFiles(Path folder) throws IOException {
        try (Stream<Path> paths = Files.list(folder)) {
            return paths.filter(Files::isRegularFile).sorted().toList();
        }
    }

    /** A commit by the scoring service after the launch commit alone, one for each number. */
    private static Commit sideCommit(Commit launch, int number) {
        UUID scoring = GoldenKouriers.service("Golden scoring service");
        UUID kind = KourierTerm.CALIBRATED_PROBABILITY.id();
        UUID recommendation = MailKourier.recommendationId(launch.kourier(), scoring, launch.kourier(),
                KourierTerm.ASSERT_MOVE.id(), KourierTerm.CHOOSE_DISPOSITION.id(), KourierTerm.ARCHIVE_MAIL.id());
        return new CommitBuilder(launch.kourier(), scoring, KourierTerm.KOURIER_MODULE.id(),
                launch.time() + 100 + number, List.of(launch))
                .semantic(MailKourier.scoreId(recommendation, scoring, kind),
                        KourierPattern.RECOMMENDATION_SCORE, recommendation, kind, 0.41f, (long) number)
                .seal(GoldenKouriers.key("Golden scoring service"));
    }

    /** The settled kourier with the signature of its last commit changed. */
    private static byte[] tampered() {
        List<Commit> commits = new ArrayList<>(KourierFile.read(settled));
        Commit last = commits.removeLast();
        SemanticChronology seal = last.seal();
        int index = KourierPattern.COMMIT_SEAL.indexOf("Signature");
        byte[] signature = last.signature();
        signature[0] ^= 1;
        SemanticVersion.Builder version = seal.getSemanticVersions(0).toBuilder()
                .setFields(index, Field.newBuilder().setBytesValue(ByteString.copyFrom(signature)));
        commits.add(new Commit(last.stamp(), last.records(), seal.toBuilder().setSemanticVersions(0, version).build()));
        return KourierFile.bytes(commits);
    }

    @Test
    void theThreeGoldenFilesInAnyOrderLeaveTheSettledFile(@TempDir Path temp) throws IOException {
        List<List<byte[]>> orders = List.of(
                List.of(fresh, midRound, settled), List.of(fresh, settled, midRound),
                List.of(midRound, fresh, settled), List.of(midRound, settled, fresh),
                List.of(settled, fresh, midRound), List.of(settled, midRound, fresh));
        byte[] headHash = KourierFile.heads(KourierFile.read(settled)).getLast().hash();
        for (int i = 0; i < orders.size(); i++) {
            Path folder = temp.resolve("station-" + i);
            FileKourierStation station = FileKourierStation.open(folder, registry);
            for (byte[] delivery : orders.get(i)) {
                station.accept(delivery);
            }
            List<Path> files = stateFiles(folder);
            assertEquals(1, files.size(), "one file for the kourier");
            assertEquals(KourierTransport.fileName(kourier, headHash), files.getFirst().getFileName().toString());
            assertArrayEquals(settled, Files.readAllBytes(files.getFirst()));
            assertEquals(files.getFirst(), station.file(kourier).orElseThrow());
            assertEquals(List.of(kourier), station.kouriers());
            assertArrayEquals(settled, KourierFile.bytes(station.commits(kourier).orElseThrow()));
            assertEquals(List.of(files.getFirst().getFileName().toString(), FileKourierStation.ACCEPTED_FOLDER,
                    FileKourierStation.DEAD_LETTER_FOLDER, FileKourierStation.DELIVERY_FOLDER), names(folder));
        }
    }

    @Test
    void receiptsTellNewCommitsFromDuplicates(@TempDir Path temp) {
        FileKourierStation station = FileKourierStation.open(temp, registry);
        assertEquals(Receipt.ACCEPTED, station.accept(midRound));
        assertEquals(Receipt.DUPLICATE, station.accept(midRound));
        assertEquals(Receipt.DUPLICATE, station.accept(fresh));
        assertEquals(Receipt.ACCEPTED, station.accept(settled));
        assertEquals(Receipt.DUPLICATE, station.accept(settled));
        assertEquals(Receipt.DUPLICATE, station.accept(midRound));
    }

    @Test
    void aDuplicateLeavesTheStoredBytesUntouched(@TempDir Path temp) throws IOException {
        FileKourierStation station = FileKourierStation.open(temp, registry);
        station.accept(settled);
        Path file = station.file(kourier).orElseThrow();
        Object fileKey = Files.readAttributes(file, "unix:ino").get("ino");
        Map<String, byte[]> before = snapshot(temp);
        assertEquals(Receipt.DUPLICATE, station.accept(fresh));
        assertEquals(Receipt.DUPLICATE, station.accept(midRound));
        assertEquals(Receipt.DUPLICATE, station.accept(settled));
        assertSameSnapshot(before, snapshot(temp));
        assertEquals(fileKey, Files.readAttributes(file, "unix:ino").get("ino"), "the file was not replaced");
    }

    @Test
    void aTamperedFileIsRefusedWithTheStoreUnchanged(@TempDir Path temp) throws IOException {
        FileKourierStation station = FileKourierStation.open(temp, registry);
        station.accept(midRound);
        List<UUID> told = new CopyOnWriteArrayList<>();
        station.onChange(told::add);
        Path file = station.file(kourier).orElseThrow();
        byte[] stored = Files.readAllBytes(file);
        byte[] tampered = tampered();

        KourierException refusal = assertThrows(KourierException.class, () -> station.accept(tampered));
        assertTrue(refusal.getMessage().contains("signature"), refusal.getMessage());

        assertEquals(List.of(file), stateFiles(temp));
        assertArrayEquals(stored, Files.readAllBytes(file));
        assertEquals(3, station.commits(kourier).orElseThrow().size());
        assertTrue(told.isEmpty());

        List<String> deadLetters = names(temp.resolve(FileKourierStation.DEAD_LETTER_FOLDER));
        assertEquals(2, deadLetters.size(), deadLetters.toString());
        Path deadLetter = temp.resolve(FileKourierStation.DEAD_LETTER_FOLDER);
        assertArrayEquals(tampered, Files.readAllBytes(deadLetter.resolve(deadLetters.get(0))));
        assertTrue(Files.readString(deadLetter.resolve(deadLetters.get(1))).contains("signature"));

        FileKourierStation reopened = FileKourierStation.open(temp, registry);
        assertArrayEquals(stored, KourierFile.bytes(reopened.commits(kourier).orElseThrow()));
    }

    @Test
    void damagedTruncatedAndPartialDeliveriesAreRefused(@TempDir Path temp) throws IOException {
        FileKourierStation station = FileKourierStation.open(temp, registry);
        station.accept(fresh);
        byte[] stored = Files.readAllBytes(station.file(kourier).orElseThrow());

        byte[] flipped = settled.clone();
        flipped[flipped.length / 2] ^= 0x40;
        assertThrows(KourierException.class, () -> station.accept(flipped));

        byte[] truncated = Arrays.copyOf(settled, settled.length - 7);
        assertThrows(KourierException.class, () -> station.accept(truncated));

        List<Commit> withoutLaunch = KourierFile.read(settled).subList(1, 3);
        ByteString.Output partial = ByteString.newOutput();
        for (Commit commit : withoutLaunch) {
            for (dev.ikm.tinkar.schema.TinkarMsg message : commit.messages()) {
                message.writeDelimitedTo(partial);
            }
        }
        assertThrows(KourierException.class, () -> station.accept(partial.toByteString().toByteArray()));

        assertThrows(KourierException.class, () -> station.accept(new byte[0]));

        assertEquals(1, stateFiles(temp).size());
        assertArrayEquals(stored, Files.readAllBytes(station.file(kourier).orElseThrow()));
        assertEquals(1, station.commits(kourier).orElseThrow().size());
    }

    @Test
    void aKeyTheStationDoesNotTrustVerifiesNothing(@TempDir Path temp) throws IOException {
        FileKourierStation station = FileKourierStation.open(temp, keySemantic -> Optional.empty());
        KourierException refusal = assertThrows(KourierException.class, () -> station.accept(fresh));
        assertTrue(refusal.getMessage().contains("not a trusted service key"), refusal.getMessage());
        assertTrue(station.kouriers().isEmpty());
        assertTrue(stateFiles(temp).isEmpty());
        assertEquals(Optional.empty(), station.commits(kourier));
    }

    @Test
    void theStationVerifiesWithPublicKeysAlone(@TempDir Path temp) {
        for (String name : List.of("Golden mail adapter", "Golden scoring service", "Golden language service",
                "Golden kernel", "Golden curator")) {
            ServiceKey trusted = registry.key(GoldenKouriers.key(name).keySemantic()).orElseThrow();
            assertEquals(null, trusted.privateKey(), "the registry holds no private key");
        }
        FileKourierStation station = FileKourierStation.open(temp, registry);
        assertEquals(Receipt.ACCEPTED, station.accept(settled));
    }

    @Test
    void twoCommitsByOneServiceWithTheSamePriorsAreBothKept(@TempDir Path temp) throws IOException {
        Commit launch = KourierFile.read(fresh).getFirst();
        Commit first = sideCommit(launch, 1);
        Commit second = sideCommit(launch, 2);
        assertEquals(first.author(), second.author());
        assertEquals(first.priors(), second.priors());

        FileKourierStation station = FileKourierStation.open(temp, registry);
        assertEquals(Receipt.ACCEPTED, station.accept(KourierFile.bytes(List.of(launch, second))));
        assertEquals(Receipt.ACCEPTED, station.accept(KourierFile.bytes(List.of(launch, first))));
        assertEquals(Receipt.ACCEPTED, station.accept(settled));

        List<Commit> expected = new ArrayList<>(KourierFile.read(settled));
        expected.add(first);
        expected.add(second);
        List<Commit> keptCommits = station.commits(kourier).orElseThrow();
        assertEquals(8, keptCommits.size());
        assertArrayEquals(KourierFile.bytes(expected), Files.readAllBytes(station.file(kourier).orElseThrow()));
        assertEquals(1, stateFiles(temp).size());
    }

    @Test
    void concurrentDeliveriesForOneKourierLoseNoCommit(@TempDir Path temp) throws Exception {
        Commit launch = KourierFile.read(fresh).getFirst();
        List<Commit> all = new ArrayList<>(KourierFile.read(settled));
        List<byte[]> deliveries = new ArrayList<>();
        deliveries.add(fresh);
        deliveries.add(midRound);
        deliveries.add(settled);
        for (int i = 0; i < 24; i++) {
            Commit side = sideCommit(launch, i);
            all.add(side);
            deliveries.add(KourierFile.bytes(List.of(launch, side)));
        }
        FileKourierStation station = FileKourierStation.open(temp, registry);
        List<UUID> told = new CopyOnWriteArrayList<>();
        station.onChange(told::add);

        ExecutorService pool = Executors.newFixedThreadPool(deliveries.size());
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Receipt>> receipts = new ArrayList<>();
            for (byte[] delivery : deliveries) {
                Callable<Receipt> task = () -> {
                    start.await();
                    return station.accept(delivery);
                };
                receipts.add(pool.submit(task));
            }
            start.countDown();
            int accepted = 0;
            for (Future<Receipt> receipt : receipts) {
                if (receipt.get(60, TimeUnit.SECONDS) == Receipt.ACCEPTED) {
                    accepted++;
                }
            }
            assertTrue(accepted >= 25, "every side commit and at least one golden file was new: " + accepted);
            assertEquals(accepted, told.size());
        } finally {
            pool.shutdownNow();
        }

        byte[] expected = KourierFile.bytes(all);
        assertEquals(30, station.commits(kourier).orElseThrow().size());
        assertEquals(1, stateFiles(temp).size());
        assertArrayEquals(expected, Files.readAllBytes(station.file(kourier).orElseThrow()));
        assertTrue(names(temp.resolve(FileKourierStation.DEAD_LETTER_FOLDER)).isEmpty());
        assertFalse(names(temp).stream().anyMatch(name -> name.startsWith(".")), "no temporary file is left");

        FileKourierStation reopened = FileKourierStation.open(temp, registry);
        assertArrayEquals(expected, KourierFile.bytes(reopened.commits(kourier).orElseThrow()));
    }

    @Test
    void listenersAreToldAfterTheRename(@TempDir Path temp) {
        FileKourierStation station = FileKourierStation.open(temp, registry);
        List<String> seen = new ArrayList<>();
        station.onChange(changed -> {
            try {
                Path file = station.file(changed).orElseThrow();
                seen.add(changed + " " + Files.readAllBytes(file).length + " " + names(temp).stream()
                        .filter(name -> name.startsWith(".")).count());
            } catch (IOException e) {
                seen.add(e.toString());
            }
        });
        station.onChange(changed -> {
            throw new IllegalStateException("a failing listener does not undo a delivery");
        });
        assertEquals(Receipt.ACCEPTED, station.accept(fresh));
        assertEquals(Receipt.DUPLICATE, station.accept(fresh));
        assertThrows(KourierException.class, () -> station.accept(tampered()));
        assertEquals(Receipt.ACCEPTED, station.accept(settled));
        assertEquals(List.of(kourier + " " + fresh.length + " 0", kourier + " " + settled.length + " 0"), seen);
    }

    @Test
    void reopeningFindsTheSameKouriersAndIgnoresTemporaryFiles(@TempDir Path temp) throws IOException {
        FileKourierStation station = FileKourierStation.open(temp, registry);
        station.accept(midRound);
        Path file = station.file(kourier).orElseThrow();
        byte[] stored = Files.readAllBytes(file);
        Path leftover = temp.resolve(KourierTransport.temporaryName(file.getFileName().toString()));
        Files.write(leftover, Arrays.copyOf(settled, settled.length / 2));
        Path stray = temp.resolve(".another.kourier.pb");
        Files.write(stray, new byte[] {1, 2, 3});

        FileKourierStation reopened = FileKourierStation.open(temp, registry);
        assertEquals(List.of(kourier), reopened.kouriers());
        assertEquals(file, reopened.file(kourier).orElseThrow());
        assertArrayEquals(stored, KourierFile.bytes(reopened.commits(kourier).orElseThrow()));
        assertArrayEquals(stored, Files.readAllBytes(file));
        assertTrue(Files.exists(leftover));
        assertTrue(Files.exists(stray));

        assertEquals(Receipt.DUPLICATE, reopened.accept(fresh));
        assertEquals(Receipt.ACCEPTED, reopened.accept(settled));
        assertArrayEquals(settled, Files.readAllBytes(reopened.file(kourier).orElseThrow()));
        assertEquals(1, stateFiles(temp).stream()
                .filter(path -> !path.getFileName().toString().startsWith(".")).count());
    }

    @Test
    void twoStateFilesLeftByAnInterruptionAreMergedOnReopening(@TempDir Path temp) throws IOException {
        byte[] freshHead = KourierFile.heads(KourierFile.read(fresh)).getLast().hash();
        byte[] midHead = KourierFile.heads(KourierFile.read(midRound)).getLast().hash();
        Files.write(temp.resolve(KourierTransport.fileName(kourier, freshHead)), fresh);
        Files.write(temp.resolve(KourierTransport.fileName(kourier, midHead)), midRound);

        FileKourierStation station = FileKourierStation.open(temp, registry);
        assertEquals(List.of(kourier), station.kouriers());
        List<Path> files = stateFiles(temp);
        assertEquals(1, files.size());
        assertEquals(KourierTransport.fileName(kourier, midHead), files.getFirst().getFileName().toString());
        assertArrayEquals(midRound, Files.readAllBytes(files.getFirst()));
    }

    @Test
    void aStateFileThatDoesNotVerifyStopsTheStationFromOpening(@TempDir Path temp) throws IOException {
        Files.write(temp.resolve("damaged.kourier.pb"), tampered());
        assertThrows(KourierException.class, () -> FileKourierStation.open(temp, registry));
    }

    @Test
    void deliveredFilesMoveToAcceptedOrDeadLetter(@TempDir Path temp) throws IOException {
        FileKourierStation station = FileKourierStation.open(temp, registry);
        Path in = temp.resolve(FileKourierStation.DELIVERY_FOLDER);
        Files.write(in.resolve("a-settled.kourier.pb"), settled);
        Files.write(in.resolve("b-fresh.kourier.pb"), fresh);
        Files.write(in.resolve("c-tampered.kourier.pb"), tampered());
        Files.write(in.resolve(".d-still-arriving.kourier.pb.part"), midRound);

        List<FileKourierStation.Delivered> done = station.acceptDelivered();
        assertEquals(3, done.size());
        assertEquals(new FileKourierStation.Delivered("a-settled.kourier.pb", Optional.of(Receipt.ACCEPTED), ""),
                done.get(0));
        assertEquals(new FileKourierStation.Delivered("b-fresh.kourier.pb", Optional.of(Receipt.DUPLICATE), ""),
                done.get(1));
        assertEquals("c-tampered.kourier.pb", done.get(2).fileName());
        assertEquals(Optional.empty(), done.get(2).receipt());
        assertTrue(done.get(2).refusal().contains("signature"));

        assertEquals(List.of(".d-still-arriving.kourier.pb.part"), names(in));
        assertEquals(List.of("a-settled.kourier.pb", "b-fresh.kourier.pb"),
                names(temp.resolve(FileKourierStation.ACCEPTED_FOLDER)));
        assertEquals(List.of("c-tampered.kourier.pb", "c-tampered.kourier.pb.reason.txt"),
                names(temp.resolve(FileKourierStation.DEAD_LETTER_FOLDER)));
        assertArrayEquals(settled, Files.readAllBytes(station.file(kourier).orElseThrow()));
        assertTrue(station.acceptDelivered().isEmpty());
    }

    @Test
    void aKourierIsSetAsideWhenItsHopBudgetIsSpent(@TempDir Path temp) {
        FileKourierStation golden = FileKourierStation.open(temp.resolve("golden"), registry);
        golden.accept(settled);
        assertFalse(golden.isSetAside(kourier), "five commits after launch, a budget of sixteen");
        assertTrue(golden.setAside().isEmpty());
        assertFalse(golden.isSetAside(UUID.randomUUID()));

        Commit launch = MailKourier.launch(GoldenKouriers.message(), UUID.randomUUID(), 2L,
                GoldenKouriers.key("Golden mail adapter"),
                registry.readersFor(KourierTerm.MAIL_TRIAGE.id()), ServiceKey.testRandom("hop budget test"));
        FileKourierStation station = FileKourierStation.open(temp.resolve("budget"), registry);
        station.accept(KourierFile.bytes(List.of(launch)));
        assertFalse(station.isSetAside(launch.kourier()));
        station.accept(KourierFile.bytes(List.of(launch, sideCommit(launch, 1))));
        assertFalse(station.isSetAside(launch.kourier()));
        station.accept(KourierFile.bytes(List.of(launch, sideCommit(launch, 2))));
        assertTrue(station.isSetAside(launch.kourier()));
        assertEquals(List.of(launch.kourier()), station.setAside());

        assertEquals(Receipt.ACCEPTED, station.accept(KourierFile.bytes(List.of(launch, sideCommit(launch, 3)))),
                "a set-aside kourier still keeps every valid commit");
        assertEquals(4, station.commits(launch.kourier()).orElseThrow().size());
    }
}
