package network.ike.kourier.transport;

import network.ike.kourier.KourierFile;
import network.ike.kourier.api.KourierTransport;
import network.ike.kourier.golden.GoldenKouriers;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/**
 * The file transport against rules D1, D2 and D5.
 */
class FileKourierTransportTest {

    private final FileKourierTransport transport = new FileKourierTransport();
    private final UUID kourier = Golden.kourier();
    private final byte[] headHash = Golden.headHash(GoldenKouriers.settled());
    private final String finalName = KourierTransport.fileName(kourier, headHash);
    private final String temporaryName = KourierTransport.temporaryName(finalName);

    @Test
    void theSettledKourierArrivesByteIdenticalWithNoTemporaryFile(@TempDir Path folder) throws IOException {
        byte[] bytes = Golden.settledBytes();

        transport.deliver(folder.toString(), kourier, headHash, bytes);

        assertEquals(List.of(finalName), Golden.names(folder));
        assertArrayEquals(bytes, Files.readAllBytes(folder.resolve(finalName)));
        assertArrayEquals(bytes, KourierFile.bytes(KourierFile.read(Files.readAllBytes(folder.resolve(finalName)))));
    }

    @Test
    void aFileUriLocatorNamesTheSameFolder(@TempDir Path folder) throws IOException {
        transport.deliver(folder.toUri().toString(), kourier, headHash, Golden.settledBytes());

        assertEquals(List.of(finalName), Golden.names(folder));
    }

    @Test
    void deliveringTheSameFileTwiceLeavesOneFile(@TempDir Path folder) throws IOException {
        byte[] bytes = Golden.settledBytes();

        transport.deliver(folder.toString(), kourier, headHash, bytes);
        transport.deliver(folder.toString(), kourier, headHash, bytes);

        assertEquals(List.of(finalName), Golden.names(folder));
        assertArrayEquals(bytes, Files.readAllBytes(folder.resolve(finalName)));
    }

    @Test
    void aMissingFolderIsNotCreated(@TempDir Path parent) {
        Path folder = parent.resolve("absent");

        assertThrows(IOException.class,
                () -> transport.deliver(folder.toString(), kourier, headHash, Golden.settledBytes()));

        assertFalse(Files.exists(folder));
    }

    @Test
    void aFailedWriteLeavesNothing(@TempDir Path folder) throws IOException {
        Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("r-xr-xr-x"));
        try {
            assumeFalse(Files.isWritable(folder), "the test user can write to a read-only folder");

            assertThrows(IOException.class,
                    () -> transport.deliver(folder.toString(), kourier, headHash, Golden.settledBytes()));

            assertEquals(List.of(), Golden.names(folder));
        } finally {
            Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("rwxr-xr-x"));
        }
    }

    @Test
    void aFailedRenameLeavesOnlyTheTemporaryFileAndARetrySucceeds(@TempDir Path folder) throws IOException {
        byte[] bytes = Golden.settledBytes();
        Path blocker = Files.createDirectory(folder.resolve(finalName));
        Path inside = Files.writeString(blocker.resolve("in-the-way"), "x");

        assertThrows(IOException.class, () -> transport.deliver(folder.toString(), kourier, headHash, bytes));

        assertEquals(List.of(temporaryName, finalName), Golden.names(folder));
        assertTrue(Files.isDirectory(blocker), "nothing is at the final name but what was there before");
        assertArrayEquals(bytes, Files.readAllBytes(folder.resolve(temporaryName)));

        Files.delete(inside);
        Files.delete(blocker);
        transport.deliver(folder.toString(), kourier, headHash, bytes);

        assertEquals(List.of(finalName), Golden.names(folder));
        assertArrayEquals(bytes, Files.readAllBytes(folder.resolve(finalName)));
    }

    @Test
    void aReaderPollingTheFolderNeverReadsAPartialFile(@TempDir Path folder) throws Exception {
        byte[] payload = new byte[2 * 1024 * 1024];
        for (int i = 0; i < payload.length; i++) {
            payload[i] = (byte) (i * 31);
        }
        AtomicBoolean done = new AtomicBoolean();
        AtomicInteger whole = new AtomicInteger();
        AtomicReference<String> partial = new AtomicReference<>();
        Thread reader = new Thread(() -> {
            while (partial.get() == null) {
                boolean last = done.get();
                try {
                    int seen = 0;
                    for (String name : Golden.names(folder)) {
                        if (!name.startsWith(".")) {
                            seen++;
                            if (Files.size(folder.resolve(name)) != payload.length) {
                                partial.set(name);
                            }
                        }
                    }
                    whole.set(seen);
                } catch (IOException e) {
                    // A temporary name listed and then renamed away. A reader skips those names.
                }
                if (last) {
                    return;
                }
            }
        });
        reader.start();
        for (int i = 0; i < 40; i++) {
            transport.deliver(folder.toString(), new UUID(7L, i), headHash, payload);
        }
        done.set(true);
        reader.join();

        assertNull(partial.get(), "a file at a final name was not whole");
        assertEquals(40, whole.get());
    }
}
