package network.ike.kourier.registry;

import dev.ikm.tinkar.schema.SemanticChronology;
import dev.ikm.tinkar.schema.TinkarMsg;
import network.ike.kourier.Ids;
import network.ike.kourier.KourierException;
import network.ike.kourier.KourierPattern;
import network.ike.kourier.RegistryFile;
import network.ike.kourier.ServiceKey;
import network.ike.kourier.api.CapabilityRegistry;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * A capability registry over a registry file on disk that loads the file again when it is
 * replaced, so a service added to the file is matched without a restart and without a new
 * registry object.
 *
 * <p>There is no background thread. Every call looks at the file first: its size, its
 * modification time and its file key (the inode, where the file system has one). When those are
 * what they were at the last look, the registry in memory answers. When they differ, or the
 * file was modified so recently that a second write could carry the same time, the file is read
 * and its SHA-256 digest compared, and new content is parsed by {@link RegistryFile}, which
 * also does all matching.
 *
 * <p>A file that is missing, unreadable or invalid never replaces a good registry: the last
 * good registry keeps answering, and {@link #lastLoadError()} reports the failure until a later
 * load succeeds. A file is invalid when {@code RegistryFile} cannot read it or when a service
 * in it has two keys that no other key replaces. Before the first good load the registry is
 * empty: it matches no service and trusts no key.
 *
 * <p>The registry file is the station's trust anchor and is not sealed. Its writer replaces it
 * atomically, as {@link RegistryFileWriter#replace} does.
 */
public final class LiveRegistry implements CapabilityRegistry {

    /** A file modified less than this long ago is read again even when its attributes match. */
    private static final long RACY_MILLIS = 2_000;

    private final Path file;
    private final Subsumption subsumption;

    private RegistryFile current;
    private FileState lastState;
    private byte[] lastDigest;
    private KourierException lastError;
    private long loads;

    /** What a look at the file sees without reading it. */
    private record FileState(long size, FileTime modified, Object fileKey) {
    }

    /**
     * Opens a live registry and loads the file. A file that cannot be loaded does not fail the
     * constructor: the registry starts empty and {@link #lastLoadError()} says why.
     *
     * @param file        the registry file
     * @param subsumption how the registry tells that one topic is a kind of another
     */
    public LiveRegistry(Path file, Subsumption subsumption) {
        this.file = Objects.requireNonNull(file, "file").toAbsolutePath();
        this.subsumption = Objects.requireNonNull(subsumption, "subsumption");
        this.current = RegistryFile.read(new byte[0], subsumption);
        registry();
    }

    /**
     * The registry file this registry reads.
     *
     * @return the file's absolute path
     */
    public Path file() {
        return file;
    }

    /**
     * Finds a trusted service key in the registry file as it is now, or in the last good
     * registry when the file cannot be loaded. A replaced key stays trusted while the file
     * still lists it.
     *
     * @param keySemantic the UUID of the Service key semantic a seal names
     * @return the key, or empty when the registry does not list such a key
     */
    @Override
    public Optional<ServiceKey> key(UUID keySemantic) {
        return registry().key(keySemantic);
    }

    /**
     * The services that handle a request topic or a broader one, most preferred first, in the
     * registry file as it is now, or in the last good registry when the file cannot be loaded.
     *
     * @param requestTopic the topic of an outstanding request
     * @return the matching capabilities, by match priority and then service UUID
     */
    @Override
    public List<Capability> servicesFor(UUID requestTopic) {
        return registry().servicesFor(requestTopic);
    }

    /**
     * The current keys of the services that are granted the content of a kourier with a request
     * topic, in the registry file as it is now, or in the last good registry when the file
     * cannot be loaded. After a key rotation published into the file, a service's key here is
     * its new one.
     *
     * @param requestTopic the request's topic concept
     * @return the published keys to grant the content key to, in match order
     */
    @Override
    public List<ServiceKey> readersFor(UUID requestTopic) {
        return registry().readersFor(requestTopic);
    }

    /**
     * The current key of a service, as {@link RegistryFile#currentKey} finds it in the registry
     * file as it is now, or in the last good registry when the file cannot be loaded.
     *
     * @param service the service concept's UUID
     * @return the current key, or empty when the registry has no key for the service
     */
    public Optional<ServiceKey> currentKey(UUID service) {
        return registry().currentKey(service);
    }

    /**
     * Why the registry file as it is now could not be loaded. The file is looked at first, so
     * the answer is about the file at the time of the call.
     *
     * @return the failure of the last load, or empty when the registry in memory is the file's
     *         content
     */
    public synchronized Optional<KourierException> lastLoadError() {
        refresh();
        return Optional.ofNullable(lastError);
    }

    /**
     * How many times a registry file has been loaded successfully. The count rises by one each
     * time new, valid content replaces the registry in memory.
     *
     * @return the number of good loads since this object was made
     */
    public synchronized long loads() {
        refresh();
        return loads;
    }

    /** Looks at the file, then returns the registry that answers: the last good one. */
    private synchronized RegistryFile registry() {
        refresh();
        return current;
    }

    private void refresh() {
        byte[] bytes;
        FileState state;
        try {
            BasicFileAttributes attributes = Files.readAttributes(file, BasicFileAttributes.class);
            state = new FileState(attributes.size(), attributes.lastModifiedTime(), attributes.fileKey());
            if (state.equals(lastState) && !isRacy(state)) {
                return;
            }
            bytes = Files.readAllBytes(file);
        } catch (IOException e) {
            lastState = null;
            lastDigest = null;
            lastError = new KourierException("The registry file " + file + " could not be read, and the registry"
                    + " loaded before it is still in use: " + e, e);
            return;
        }
        lastState = state;
        byte[] digest = Ids.digest("SHA-256").digest(bytes);
        if (Arrays.equals(digest, lastDigest)) {
            return;
        }
        lastDigest = digest;
        try {
            RegistryFile candidate = RegistryFile.read(bytes, subsumption);
            for (UUID service : keyedServices(bytes)) {
                candidate.currentKey(service);
            }
            current = candidate;
            lastError = null;
            loads++;
        } catch (RuntimeException e) {
            lastError = new KourierException("The registry file " + file + " is not valid, and the registry"
                    + " loaded before it is still in use: " + e.getMessage(), e);
        }
    }

    private static boolean isRacy(FileState state) {
        return System.currentTimeMillis() - state.modified().toMillis() < RACY_MILLIS;
    }

    /** The services that have a Service key semantic in a registry file, in file order. */
    private static Set<UUID> keyedServices(byte[] bytes) {
        Set<UUID> services = new LinkedHashSet<>();
        InputStream in = new ByteArrayInputStream(bytes);
        try {
            TinkarMsg message;
            while ((message = TinkarMsg.parseDelimitedFrom(in)) != null) {
                if (!message.hasSemanticChronology()) {
                    continue;
                }
                SemanticChronology semantic = message.getSemanticChronology();
                if (Ids.uuid(semantic.getPatternForSemanticPublicId()).equals(KourierPattern.SERVICE_KEY.id())) {
                    services.add(Ids.uuid(semantic.getReferencedComponentPublicId()));
                }
            }
        } catch (IOException e) {
            throw new KourierException("The registry file could not be read.", e);
        }
        return services;
    }
}
