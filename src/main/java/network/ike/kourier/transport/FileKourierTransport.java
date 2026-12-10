package network.ike.kourier.transport;

import network.ike.kourier.api.KourierTransport;

import java.io.IOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

/**
 * Delivers a kourier file to a folder on this machine. Rules D1 and D5.
 *
 * <p>The locator is the destination folder, as a path or a {@code file:} URI. The folder must
 * exist: the transport never creates it. The whole file is written to its temporary name in
 * that folder, forced to disk, and renamed atomically to its final name, so a reader that
 * ignores names starting with a dot never sees part of a file.
 *
 * <p>If the write fails, the temporary file is removed and nothing is left. If the rename
 * fails, the complete temporary file stays, and a later delivery writes it again and renames
 * it.
 */
public final class FileKourierTransport implements KourierTransport {

    /**
     * Creates the transport. It keeps no state, so one instance serves every folder.
     */
    public FileKourierTransport() {
    }

    /**
     * Delivers a kourier file to a folder: write to the temporary name, force to disk, rename.
     *
     * @param locator     the destination folder, as a path or a {@code file:} URI
     * @param kourier     the kourier's UUID
     * @param headHash    the commit hash of the last head in canonical order
     * @param kourierFile the bytes of the kourier file
     * @throws IOException if the folder is missing, or the file could not be written or renamed
     */
    @Override
    public void deliver(String locator, UUID kourier, byte[] headHash, byte[] kourierFile) throws IOException {
        Path folder = folder(locator);
        if (!Files.isDirectory(folder)) {
            throw new NotDirectoryException(folder.toString());
        }
        String finalName = KourierTransport.fileName(kourier, headHash);
        Path temporary = folder.resolve(KourierTransport.temporaryName(finalName));
        Path target = folder.resolve(finalName);
        try {
            writeWhole(temporary, kourierFile);
        } catch (IOException e) {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException cleanup) {
                e.addSuppressed(cleanup);
            }
            throw e;
        }
        Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE);
        forceFolder(folder);
    }

    /**
     * The folder a locator names.
     *
     * @param locator a path, or a {@code file:} URI
     * @return the folder
     */
    public static Path folder(String locator) {
        if (locator == null || locator.isBlank()) {
            throw new IllegalArgumentException("A file delivery locator names a folder.");
        }
        if (locator.startsWith("file:")) {
            return Path.of(URI.create(locator));
        }
        return Path.of(locator);
    }

    private static void writeWhole(Path file, byte[] bytes) throws IOException {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            ByteBuffer buffer = ByteBuffer.wrap(bytes);
            while (buffer.hasRemaining()) {
                channel.write(buffer);
            }
            channel.force(true);
        }
    }

    /** Makes the rename durable where the file system lets a folder be forced. */
    private static void forceFolder(Path folder) {
        try (FileChannel channel = FileChannel.open(folder, StandardOpenOption.READ)) {
            channel.force(true);
        } catch (IOException e) {
            // Not every file system opens a folder for forcing. The file is at its final name.
        }
    }
}
