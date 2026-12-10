package network.ike.kourier.station.file;

import network.ike.kourier.Commit;
import network.ike.kourier.Ids;
import network.ike.kourier.KourierException;
import network.ike.kourier.KourierFile;
import network.ike.kourier.KourierPattern;
import network.ike.kourier.KourierView;
import network.ike.kourier.api.KourierStation;
import network.ike.kourier.api.KourierTransport;
import network.ike.kourier.api.ServiceKeys;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * A station that keeps each kourier as one file in a folder.
 *
 * <p>The folder holds one state file for each kourier, named by
 * {@link KourierTransport#fileName(UUID, byte[])} for the last head in canonical order, and three
 * folders beside them: {@code in} for files a transport delivers, {@code accepted} for delivered
 * files the station has merged, and {@code dead-letter} for deliveries it refused, each with the
 * reason. A state file is replaced by writing the merged kourier to
 * {@link KourierTransport#temporaryName(String)} in the same folder, forcing it to disk and
 * renaming it, so a reader never sees part of a file. Names that start with a dot are ignored.
 *
 * <p>The station verifies and does not read: it holds the service keys' public halves and no
 * content key.
 *
 * <p>One station object serves a folder. Calls to {@link #accept(byte[])} from many threads are
 * safe, and those for one kourier take turns.
 */
public final class FileKourierStation implements KourierStation {

    /** The folder, inside the station's folder, that a transport delivers files to. */
    public static final String DELIVERY_FOLDER = "in";

    /** The folder, inside the station's folder, that keeps delivered files the station merged. */
    public static final String ACCEPTED_FOLDER = "accepted";

    /** The folder, inside the station's folder, that keeps refused deliveries and the reasons. */
    public static final String DEAD_LETTER_FOLDER = "dead-letter";

    private static final String EXTENSION = ".kourier.pb";
    private static final String REASON_EXTENSION = ".reason.txt";

    /**
     * What the station did with one file it found in its delivery folder.
     *
     * @param fileName the file's name in the delivery folder
     * @param receipt  what accepting it did, or empty when it was refused
     * @param refusal  why it was refused, or the empty string when it was accepted
     */
    public record Delivered(String fileName, Optional<Receipt> receipt, String refusal) {
    }

    /** One kourier as the station keeps it: its commits in canonical order and its state file. */
    private record Kept(List<Commit> commits, Path file) {
    }

    private final Path folder;
    private final ServiceKeys keys;
    private final Map<UUID, Kept> kept = new ConcurrentHashMap<>();
    private final Map<UUID, Object> locks = new ConcurrentHashMap<>();
    private final List<Consumer<UUID>> listeners = new CopyOnWriteArrayList<>();

    private FileKourierStation(Path folder, ServiceKeys keys) {
        this.folder = folder;
        this.keys = keys;
    }

    /**
     * Opens a station over a folder, creating the folder and its delivery, accepted and dead-letter
     * folders when they are missing. Every state file already in the folder is read and
     * verified. Temporary files left by an interrupted write are ignored. Two state files for
     * one kourier, which an interruption between a rename and the removal of the replaced file
     * leaves, are merged into one.
     *
     * @param folder the station's folder
     * @param keys   the service keys the station trusts
     * @return the station
     * @throws KourierException     if a state file in the folder does not verify
     * @throws UncheckedIOException if the folder cannot be read or created
     */
    public static FileKourierStation open(Path folder, ServiceKeys keys) {
        FileKourierStation station = new FileKourierStation(folder.toAbsolutePath().normalize(), keys);
        try {
            Files.createDirectories(station.folder);
            Files.createDirectories(station.folder.resolve(DELIVERY_FOLDER));
            Files.createDirectories(station.folder.resolve(ACCEPTED_FOLDER));
            Files.createDirectories(station.folder.resolve(DEAD_LETTER_FOLDER));
            station.load();
        } catch (IOException e) {
            throw new UncheckedIOException("The station's folder could not be opened: " + folder, e);
        }
        return station;
    }

    private void load() throws IOException {
        Map<UUID, List<Path>> files = new HashMap<>();
        Map<UUID, List<Commit>> commits = new HashMap<>();
        for (Path file : visibleFiles(folder)) {
            if (!file.getFileName().toString().endsWith(EXTENSION)) {
                continue;
            }
            List<Commit> read;
            UUID kourier;
            try {
                read = KourierFile.read(Files.readAllBytes(file));
                kourier = KourierFile.verify(read, keys);
            } catch (KourierException e) {
                throw new KourierException("The state file " + file.getFileName() + " does not verify: "
                        + e.getMessage(), e);
            }
            files.computeIfAbsent(kourier, key -> new ArrayList<>()).add(file);
            commits.merge(kourier, read, KourierFile::merge);
        }
        for (Map.Entry<UUID, List<Path>> entry : files.entrySet()) {
            UUID kourier = entry.getKey();
            List<Commit> merged = KourierFile.order(commits.get(kourier));
            Path expected = folder.resolve(stateName(kourier, merged));
            List<Path> found = entry.getValue();
            if (found.size() == 1 && found.getFirst().equals(expected)) {
                kept.put(kourier, new Kept(List.copyOf(merged), expected));
                continue;
            }
            KourierFile.verify(merged, keys);
            write(expected, KourierFile.bytes(merged));
            for (Path file : found) {
                if (!file.equals(expected)) {
                    Files.deleteIfExists(file);
                }
            }
            forceFolder(folder);
            kept.put(kourier, new Kept(List.copyOf(merged), expected));
        }
    }

    /**
     * Accepts a delivered kourier file. The whole delivered file is verified against the trusted
     * service keys before anything is stored, and the merged kourier is verified again before it
     * replaces the state file. The state file is replaced by write, force and atomic rename, and
     * listeners are told after the rename.
     *
     * @param kourierFile the bytes of a kourier file
     * @return {@link Receipt#ACCEPTED} when at least one commit was new, {@link Receipt#DUPLICATE}
     *         when every commit was already kept, in which case the stored bytes are untouched
     * @throws KourierException     if the delivery does not verify. The refused bytes and the
     *                              reason are kept in the dead-letter folder, and no kourier
     *                              changes.
     * @throws UncheckedIOException if the state file could not be made durable. No kourier
     *                              changes.
     */
    @Override
    public Receipt accept(byte[] kourierFile) {
        try {
            return receive(kourierFile);
        } catch (KourierException e) {
            String name = HexFormat.of().formatHex(Ids.digest("SHA-256").digest(kourierFile), 0, 8) + EXTENSION;
            try {
                Path refused = folder.resolve(DEAD_LETTER_FOLDER).resolve(name);
                write(refused, kourierFile);
                writeReason(refused, e.getMessage());
            } catch (IOException io) {
                e.addSuppressed(io);
            }
            throw e;
        }
    }

    /**
     * Accepts every file waiting in the delivery folder, in name order, and moves each one out:
     * to the accepted folder when it was merged or was a duplicate, to the dead-letter folder
     * with its reason when it was refused. Names that start with a dot are files a transport is
     * still writing and are left alone.
     *
     * @return what was done with each file, in name order
     * @throws UncheckedIOException if a file could not be read or moved
     */
    public List<Delivered> acceptDelivered() {
        List<Delivered> result = new ArrayList<>();
        try {
            for (Path file : visibleFiles(folder.resolve(DELIVERY_FOLDER))) {
                String name = file.getFileName().toString();
                byte[] bytes = Files.readAllBytes(file);
                try {
                    Receipt receipt = receive(bytes);
                    Files.move(file, folder.resolve(ACCEPTED_FOLDER).resolve(name),
                            StandardCopyOption.REPLACE_EXISTING);
                    result.add(new Delivered(name, Optional.of(receipt), ""));
                } catch (KourierException e) {
                    Path refused = folder.resolve(DEAD_LETTER_FOLDER).resolve(name);
                    Files.move(file, refused, StandardCopyOption.REPLACE_EXISTING);
                    writeReason(refused, e.getMessage());
                    result.add(new Delivered(name, Optional.empty(), String.valueOf(e.getMessage())));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("The delivery folder could not be processed.", e);
        }
        return result;
    }

    private Receipt receive(byte[] kourierFile) {
        List<Commit> delivered;
        UUID kourier;
        try {
            delivered = KourierFile.read(kourierFile);
            kourier = KourierFile.verify(delivered, keys);
        } catch (KourierException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new KourierException("The delivery is not a kourier file: " + e, e);
        }
        synchronized (locks.computeIfAbsent(kourier, key -> new Object())) {
            Kept current = kept.get(kourier);
            List<Commit> mine = current == null ? List.of() : current.commits();
            Map<UUID, Commit> held = new HashMap<>();
            for (Commit commit : mine) {
                held.put(commit.id(), commit);
            }
            boolean anyNew = false;
            for (Commit commit : delivered) {
                Commit same = held.get(commit.id());
                if (same == null) {
                    anyNew = true;
                } else if (!Arrays.equals(same.hash(), commit.hash())) {
                    throw new KourierException("Commit " + commit.id()
                            + ": the station keeps a commit with this STAMP and other content.");
                }
            }
            if (!anyNew) {
                return Receipt.DUPLICATE;
            }
            List<Commit> merged = KourierFile.merge(mine, delivered);
            KourierFile.verify(merged, keys);
            Path file = folder.resolve(stateName(kourier, merged));
            try {
                write(file, KourierFile.bytes(merged));
                if (current != null && !current.file().equals(file)) {
                    Files.deleteIfExists(current.file());
                }
                forceFolder(folder);
            } catch (IOException e) {
                throw new UncheckedIOException("Kourier " + kourier + " could not be stored.", e);
            }
            kept.put(kourier, new Kept(List.copyOf(merged), file));
        }
        for (Consumer<UUID> listener : listeners) {
            try {
                listener.accept(kourier);
            } catch (RuntimeException e) {
                // The delivery is already durable. A failing listener does not undo it.
            }
        }
        return Receipt.ACCEPTED;
    }

    /**
     * The commits of a kourier, in canonical order.
     *
     * @param kourier the kourier's UUID
     * @return the commits, or empty when the station has no such kourier
     */
    @Override
    public Optional<List<Commit>> commits(UUID kourier) {
        Kept current = kept.get(kourier);
        return current == null ? Optional.empty() : Optional.of(current.commits());
    }

    /**
     * Every kourier the station keeps.
     *
     * @return the kouriers' UUIDs, in UUID order
     */
    @Override
    public List<UUID> kouriers() {
        return new ArrayList<>(new TreeMap<>(kept).keySet());
    }

    /**
     * Registers a listener that is told the UUID of a kourier each time a delivery adds a commit
     * to it. The listener is called on the accepting thread after the state file has been
     * renamed into place. A duplicate or refused delivery tells no one. An exception a listener
     * throws is dropped, because the delivery is already durable.
     *
     * @param listener the listener
     */
    @Override
    public void onChange(Consumer<UUID> listener) {
        listeners.add(listener);
    }

    /**
     * The state file of a kourier.
     *
     * @param kourier the kourier's UUID
     * @return the file's path, or empty when the station has no such kourier
     */
    public Optional<Path> file(UUID kourier) {
        Kept current = kept.get(kourier);
        return current == null ? Optional.empty() : Optional.of(current.file());
    }

    /**
     * The station's folder.
     *
     * @return the absolute path of the folder
     */
    public Path folder() {
        return folder;
    }

    /**
     * Whether a kourier is set aside for a person: the number of its commits after the launch
     * commit has reached the hop budget its envelope names (rule D9). The station counts and never
     * rewrites a field. A kourier that is set aside is still kept, and later deliveries for it
     * are still accepted, because the station never drops a valid commit.
     *
     * @param kourier the kourier's UUID
     * @return true when the station keeps the kourier and its hop budget is spent
     */
    public boolean isSetAside(UUID kourier) {
        Kept current = kept.get(kourier);
        if (current == null) {
            return false;
        }
        List<KourierView.Entry> envelope = KourierView.of(current.commits()).history(kourier);
        if (envelope.isEmpty()) {
            return false;
        }
        long budget = envelope.getLast().field(KourierPattern.KOURIER_ENVELOPE, "Hop budget").getLong().getValue();
        return current.commits().size() - 1 >= budget;
    }

    /**
     * The kouriers that are set aside for a person because their hop budget is spent.
     *
     * @return the kouriers' UUIDs, in UUID order
     */
    public List<UUID> setAside() {
        List<UUID> result = new ArrayList<>();
        for (UUID kourier : kouriers()) {
            if (isSetAside(kourier)) {
                result.add(kourier);
            }
        }
        return result;
    }

    private static String stateName(UUID kourier, List<Commit> ordered) {
        return KourierTransport.fileName(kourier, KourierFile.heads(ordered).getLast().hash());
    }

    /** Writes bytes to the temporary name beside a file, forces them to disk and renames. */
    private static void write(Path file, byte[] bytes) throws IOException {
        Path temporary = file.resolveSibling(KourierTransport.temporaryName(file.getFileName().toString()));
        try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            ByteBuffer buffer = ByteBuffer.wrap(bytes);
            while (buffer.hasRemaining()) {
                channel.write(buffer);
            }
            channel.force(true);
        }
        try {
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            Files.deleteIfExists(temporary);
            throw e;
        }
    }

    private static void writeReason(Path refused, String reason) throws IOException {
        Files.writeString(refused.resolveSibling(refused.getFileName() + REASON_EXTENSION),
                String.valueOf(reason) + System.lineSeparator(), StandardCharsets.UTF_8);
    }

    /** Forces a folder's entries to disk where the file system allows it. */
    private static void forceFolder(Path folder) {
        try (FileChannel channel = FileChannel.open(folder, StandardOpenOption.READ)) {
            channel.force(true);
        } catch (IOException e) {
            // Not every file system lets a folder be forced. The file itself was forced.
        }
    }

    /** The regular files of a folder whose names do not start with a dot, in name order. */
    private static List<Path> visibleFiles(Path folder) throws IOException {
        List<Path> files = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(folder)) {
            for (Path file : stream) {
                if (!file.getFileName().toString().startsWith(".") && Files.isRegularFile(file)) {
                    files.add(file);
                }
            }
        }
        files.sort((a, b) -> a.getFileName().toString().compareTo(b.getFileName().toString()));
        return files;
    }
}
