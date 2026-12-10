package network.ike.kourier.keys;

import network.ike.kourier.KourierException;
import network.ike.kourier.ServiceKey;
import network.ike.kourier.api.KeyVault;

import javax.crypto.KeyAgreement;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * A key vault that keeps each service's private keys in files on the station.
 *
 * <p>The vault's folder has mode 700 and holds one folder of mode 700 for each service, named
 * by the service's UUID. Key number <i>n</i> of a service is three files of mode 600:
 *
 * <ul>
 * <li>{@code key-n.signing.pk8}: the Ed25519 private key, PKCS#8 encoded;</li>
 * <li>{@code key-n.encryption.pk8}: the X25519 private key, PKCS#8 encoded;</li>
 * <li>{@code key-n.pub}: the 32 raw bytes of the Ed25519 public key, then the 32 raw bytes of
 * the X25519 public key. It is written last, so a key exists once this file does.</li>
 * </ul>
 *
 * <p>A rotation adds key number <i>n</i>+1 and removes nothing, so signatures made with an older
 * key can still be attributed and grants made to an older key still open.
 *
 * <p>The vault refuses a folder under the user's {@code ike-dev} directory, which is synced to
 * other machines: a private key stays on the station that generated it.
 */
public final class FileKeyVault implements KeyVault {

    private static final Set<PosixFilePermission> FOLDER_MODE = PosixFilePermissions.fromString("rwx------");
    private static final Set<PosixFilePermission> FILE_MODE = PosixFilePermissions.fromString("rw-------");
    private static final byte[] X25519_PREFIX = HexFormat.of().parseHex("302a300506032b656e032100");
    private static final Object GENERATION = new Object();
    private static final String PREFIX = "key-";
    private static final String PUBLIC_SUFFIX = ".pub";
    private static final String SIGNING_SUFFIX = ".signing.pk8";
    private static final String ENCRYPTION_SUFFIX = ".encryption.pk8";

    private final Path folder;

    /**
     * Opens the vault in a folder, creating the folder with mode 700 when it does not exist.
     *
     * @param folder the folder that holds the private keys, outside the user's {@code ike-dev}
     *               directory
     * @throws KourierException if the folder is under the user's {@code ike-dev} directory, is
     *                          not a folder, is open to other users, or cannot be created. A
     *                          refused folder is not created.
     */
    public FileKeyVault(Path folder) {
        this(folder, Path.of(System.getProperty("user.home"), "ike-dev"));
    }

    /**
     * Opens the vault in a folder, refusing one under a named synced directory.
     *
     * @param folder the folder that holds the private keys
     * @param synced the directory no private key may be written under
     */
    FileKeyVault(Path folder, Path synced) {
        Path absolute = folder.toAbsolutePath().normalize();
        if (isUnder(absolute, synced)) {
            throw new KourierException("A private key is never kept under " + synced
                    + ", which is synced to other machines: " + absolute);
        }
        if (!absolute.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            throw new KourierException("The key folder's file system has no owner-only file modes: " + absolute);
        }
        try {
            if (Files.exists(absolute, LinkOption.NOFOLLOW_LINKS)) {
                requireOwnerOnly(absolute, true);
            } else {
                Files.createDirectories(absolute.getParent());
                try {
                    Files.createDirectory(absolute, PosixFilePermissions.asFileAttribute(FOLDER_MODE));
                } catch (FileAlreadyExistsException e) {
                    // Another vault made the folder between the test and the creation.
                    requireOwnerOnly(absolute, true);
                }
            }
        } catch (IOException e) {
            throw new KourierException("The key folder could not be opened: " + absolute, e);
        }
        this.folder = absolute;
    }

    /**
     * The folder that holds the private keys.
     *
     * @return the folder's absolute path
     */
    public Path folder() {
        return folder;
    }

    /**
     * The current keys of a service that runs on this station, generating key number one with
     * {@link ServiceKey#generate(UUID, int)} on first use.
     *
     * @param service the service concept's UUID
     * @return the service's highest-numbered keys, with both private halves
     */
    public ServiceKey enroll(UUID service) {
        synchronized (GENERATION) {
            try (FileChannel channel = lockChannel(); FileLock lock = channel.lock()) {
                int current = currentNumber(service);
                if (current == 0) {
                    return store(ServiceKey.generate(service, 1), 1);
                }
                return load(service, current);
            } catch (IOException e) {
                throw new KourierException("The key folder could not be locked: " + folder, e);
            }
        }
    }

    /**
     * The current keys of a service that runs on this station: its highest-numbered keys.
     *
     * @param service the service concept's UUID
     * @return the keys, with both private halves
     * @throws KourierException if the service has no key on this station
     */
    @Override
    public ServiceKey serviceKey(UUID service) {
        int current = currentNumber(service);
        if (current == 0) {
            throw new KourierException("Service " + service + " has no key on this station.");
        }
        return load(service, current);
    }

    /**
     * Replaces a service's keys with new ones, numbered one more than its current keys. The
     * older private keys are kept: {@link #key(UUID)} and {@link #history(UUID)} return them.
     *
     * @param service the service concept's UUID
     * @return the new keys, with both private halves
     * @throws KourierException if the service has no key on this station to replace
     */
    @Override
    public ServiceKey rotate(UUID service) {
        synchronized (GENERATION) {
            try (FileChannel channel = lockChannel(); FileLock lock = channel.lock()) {
                int current = currentNumber(service);
                if (current == 0) {
                    throw new KourierException("Service " + service + " has no key on this station to replace.");
                }
                return store(ServiceKey.generate(service, current + 1), current + 1);
            } catch (IOException e) {
                throw new KourierException("The key folder could not be locked: " + folder, e);
            }
        }
    }

    /**
     * Finds keys this station holds by the Service key semantic that publishes them, whether they
     * are a service's current keys or older ones. A service opens a grant made to an older key
     * with what this returns.
     *
     * @param keySemantic the UUID of a Service key semantic, as a seal or a grant names it
     * @return the keys, with both private halves, or empty when this station holds no such keys
     */
    public Optional<ServiceKey> key(UUID keySemantic) {
        for (UUID service : services()) {
            int current = currentNumber(service);
            for (int number = 1; number <= current; number++) {
                if (ServiceKey.keySemanticId(service, number).equals(keySemantic)) {
                    return Optional.of(load(service, number));
                }
            }
        }
        return Optional.empty();
    }

    /**
     * Every key a service has had on this station, oldest first: key number one, then each
     * rotation. {@link ServiceKeyPublication} publishes them from this list.
     *
     * @param service the service concept's UUID
     * @return the keys in number order, each with both private halves; empty when the service
     *         has no key on this station
     */
    public List<ServiceKey> history(UUID service) {
        List<ServiceKey> keys = new ArrayList<>();
        int current = currentNumber(service);
        for (int number = 1; number <= current; number++) {
            keys.add(load(service, number));
        }
        return keys;
    }

    /**
     * The services that have a key on this station.
     *
     * @return the service concepts' UUIDs, in UUID text order
     */
    public List<UUID> services() {
        List<UUID> services = new ArrayList<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(folder)) {
            for (Path entry : entries) {
                UUID service = serviceOf(entry.getFileName().toString());
                if (service != null && Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS)
                        && currentNumber(service) > 0) {
                    services.add(service);
                }
            }
        } catch (IOException e) {
            throw new KourierException("The key folder could not be read: " + folder, e);
        }
        services.sort((a, b) -> a.toString().compareTo(b.toString()));
        return services;
    }

    private static UUID serviceOf(String name) {
        try {
            UUID service = UUID.fromString(name);
            return service.toString().equals(name) ? service : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private Path serviceFolder(UUID service) {
        return folder.resolve(service.toString());
    }

    /** The highest key number whose public file exists, counting from one without a gap. */
    private int currentNumber(UUID service) {
        Path serviceFolder = serviceFolder(service);
        int number = 0;
        while (Files.isRegularFile(serviceFolder.resolve(PREFIX + (number + 1) + PUBLIC_SUFFIX),
                LinkOption.NOFOLLOW_LINKS)) {
            number++;
        }
        return number;
    }

    private FileChannel lockChannel() throws IOException {
        Path lock = folder.resolve(".lock");
        return FileChannel.open(lock, Set.of(StandardOpenOption.CREATE, StandardOpenOption.WRITE),
                PosixFilePermissions.asFileAttribute(FILE_MODE));
    }

    private ServiceKey store(ServiceKey key, int number) {
        Path serviceFolder = serviceFolder(key.service());
        try {
            if (Files.exists(serviceFolder, LinkOption.NOFOLLOW_LINKS)) {
                requireOwnerOnly(serviceFolder, true);
            } else {
                Files.createDirectory(serviceFolder, PosixFilePermissions.asFileAttribute(FOLDER_MODE));
            }
            byte[] publics = new byte[64];
            System.arraycopy(key.publicKey(), 0, publics, 0, 32);
            System.arraycopy(key.encryptionPublicKey(), 0, publics, 32, 32);
            write(serviceFolder.resolve(PREFIX + number + SIGNING_SUFFIX), pkcs8(key.privateKey()));
            write(serviceFolder.resolve(PREFIX + number + ENCRYPTION_SUFFIX), pkcs8(key.encryptionPrivateKey()));
            write(serviceFolder.resolve(PREFIX + number + PUBLIC_SUFFIX), publics);
        } catch (IOException e) {
            throw new KourierException("Key " + number + " of service " + key.service()
                    + " could not be stored.", e);
        }
        return load(key.service(), number);
    }

    private static byte[] pkcs8(PrivateKey key) {
        if (!"PKCS#8".equals(key.getFormat()) || key.getEncoded() == null) {
            throw new KourierException("A private key that cannot be PKCS#8 encoded cannot be stored.");
        }
        return key.getEncoded();
    }

    /** Writes a file of mode 600 under a temporary name, forces it to disk, then renames it. */
    private static void write(Path file, byte[] bytes) throws IOException {
        Path temporary = file.resolveSibling("." + file.getFileName() + ".tmp");
        Files.deleteIfExists(temporary);
        FileAttribute<Set<PosixFilePermission>> mode = PosixFilePermissions.asFileAttribute(FILE_MODE);
        try (FileChannel channel = FileChannel.open(temporary,
                Set.of(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE), mode)) {
            ByteBuffer buffer = ByteBuffer.wrap(bytes);
            while (buffer.hasRemaining()) {
                channel.write(buffer);
            }
            channel.force(true);
        }
        Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE);
    }

    private ServiceKey load(UUID service, int number) {
        Path serviceFolder = serviceFolder(service);
        String what = "Key " + number + " of service " + service;
        try {
            requireOwnerOnly(serviceFolder, true);
            byte[] publics = read(serviceFolder.resolve(PREFIX + number + PUBLIC_SUFFIX));
            if (publics.length != 64) {
                throw new KourierException(what + " has a public key file that is not 64 bytes.");
            }
            PrivateKey signing = privateKey("Ed25519",
                    read(serviceFolder.resolve(PREFIX + number + SIGNING_SUFFIX)), what);
            PrivateKey encryption = privateKey("X25519",
                    read(serviceFolder.resolve(PREFIX + number + ENCRYPTION_SUFFIX)), what);
            ServiceKey key = new ServiceKey(service, ServiceKey.keySemanticId(service, number),
                    Arrays.copyOfRange(publics, 0, 32), signing, Arrays.copyOfRange(publics, 32, 64), encryption);
            byte[] probe = new byte[32];
            if (!key.verify(probe, key.sign(probe))) {
                throw new KourierException(what + ": the signing private key does not match its public key.");
            }
            if (!Arrays.equals(x25519Public(encryption), key.encryptionPublicKey())) {
                throw new KourierException(what + ": the encryption private key does not match its public key.");
            }
            return key;
        } catch (IOException e) {
            throw new KourierException(what + " could not be read.", e);
        }
    }

    private static byte[] read(Path file) throws IOException {
        requireOwnerOnly(file, false);
        return Files.readAllBytes(file);
    }

    private static PrivateKey privateKey(String algorithm, byte[] encoded, String what) {
        try {
            return KeyFactory.getInstance(algorithm).generatePrivate(new PKCS8EncodedKeySpec(encoded));
        } catch (GeneralSecurityException e) {
            throw new KourierException(what + " has a file that is not a PKCS#8 " + algorithm + " private key.", e);
        }
    }

    /** The public key of an X25519 private key: the agreement of the private key with the base point. */
    private static byte[] x25519Public(PrivateKey key) {
        try {
            byte[] basePoint = new byte[X25519_PREFIX.length + 32];
            System.arraycopy(X25519_PREFIX, 0, basePoint, 0, X25519_PREFIX.length);
            basePoint[X25519_PREFIX.length] = 9;
            KeyAgreement agreement = KeyAgreement.getInstance("X25519");
            agreement.init(key);
            agreement.doPhase(KeyFactory.getInstance("X25519").generatePublic(new X509EncodedKeySpec(basePoint)),
                    true);
            return agreement.generateSecret();
        } catch (GeneralSecurityException e) {
            throw new KourierException("The encryption public key could not be derived.", e);
        }
    }

    private static void requireOwnerOnly(Path path, boolean isFolder) throws IOException {
        if (isFolder ? !Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)
                : !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new KourierException((isFolder ? "Not a folder: " : "Not a file: ") + path);
        }
        Set<PosixFilePermission> mode = Files.getPosixFilePermissions(path, LinkOption.NOFOLLOW_LINKS);
        for (PosixFilePermission permission : mode) {
            if (!FOLDER_MODE.contains(permission)) {
                throw new KourierException(path + " is open to other users (mode "
                        + PosixFilePermissions.toString(mode) + "). A key " + (isFolder ? "folder has mode 700."
                        : "file has mode 600."));
            }
        }
    }

    /**
     * Tests whether a folder is, or would be, the synced directory or something inside it: by
     * its path as written, and by its path with every link in its existing part followed.
     */
    private static boolean isUnder(Path absolute, Path synced) {
        Path syncedAbsolute = synced.toAbsolutePath().normalize();
        if (absolute.startsWith(syncedAbsolute)) {
            return true;
        }
        Path real = real(absolute);
        return real.startsWith(syncedAbsolute) || real.startsWith(real(syncedAbsolute));
    }

    /** A path with its deepest existing ancestor resolved to its real path. */
    private static Path real(Path absolute) {
        Path existing = absolute;
        List<Path> missing = new ArrayList<>();
        while (existing != null && !Files.exists(existing)) {
            if (existing.getFileName() != null) {
                missing.add(existing.getFileName());
            }
            existing = existing.getParent();
        }
        if (existing == null) {
            return absolute;
        }
        try {
            Path real = existing.toRealPath();
            for (int i = missing.size() - 1; i >= 0; i--) {
                real = real.resolve(missing.get(i));
            }
            return real;
        } catch (IOException e) {
            throw new KourierException("The key folder's path could not be resolved: " + absolute, e);
        }
    }
}
