package network.ike.kourier;

import dev.ikm.tinkar.schema.PublicId;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * Identity arithmetic of the contract: name-based UUIDs, the identity of a STAMP, and the
 * conversion between a UUID and the protobuf {@link PublicId}.
 *
 * <p>Every formula here repeats one that tinkar-core already uses, so an identity computed
 * without a store equals the one a store computes.
 */
public final class Ids {

    /** The permanent namespace of the IKE starter set. A concept's UUID is {@code t5(STARTER_SET, fqn)}. */
    public static final UUID STARTER_SET = UUID.fromString("d890e06f-ec35-429a-b541-d0ead19695e2");

    /** The namespace tinkar-core derives a STAMP's UUID in. */
    public static final UUID STAMP_NAMESPACE = UUID.fromString("2801b388-44aa-11eb-b378-0242ac130002");

    /** Active state, the status of every v0 kourier commit. */
    public static final UUID ACTIVE_STATE = UUID.fromString("09f12001-0e4f-51e2-9852-44862a4a0db4");

    /** Development path, the path of every v0 kourier commit. */
    public static final UUID DEVELOPMENT_PATH = UUID.fromString("1f200ca6-960e-11e5-8994-feff819cdc9f");

    /** Concept reference (SOLOR), the key of the property a vertex names a concept with. */
    public static final UUID CONCEPT_REFERENCE = UUID.fromString("e89148c7-4fe2-52f8-abb9-6a53605d20cb");

    private Ids() {
    }

    /**
     * Derives a version 5 UUID from a namespace and a name, as tinkar-core's
     * {@code UuidT5Generator.get} does: SHA-1 over the namespace's 16 bytes and the name in UTF-8.
     *
     * @param namespace the namespace
     * @param name      the name
     * @return the derived UUID
     */
    public static UUID t5(UUID namespace, String name) {
        MessageDigest sha1 = digest("SHA-1");
        sha1.update(raw(namespace));
        sha1.update(name.getBytes(StandardCharsets.UTF_8));
        byte[] hash = sha1.digest();
        hash[6] &= 0x0f;
        hash[6] |= 0x50;
        hash[8] &= 0x3f;
        hash[8] |= (byte) 0x80;
        ByteBuffer buffer = ByteBuffer.wrap(hash);
        return new UUID(buffer.getLong(), buffer.getLong());
    }

    /**
     * The UUID of a starter-set concept or pattern, from its name without the set suffix.
     *
     * @param name the name, for example {@code "ANF topic"}
     * @return the UUID of {@code name + " (IkeFoundation)"} in the starter-set namespace
     */
    public static UUID foundation(String name) {
        return t5(STARTER_SET, name + " (IkeFoundation)");
    }

    /**
     * The UUID of a STAMP, as tinkar-core's {@code Stamp.stampUuidOf} derives it from the five
     * STAMP values.
     *
     * @param status the status concept
     * @param time   the time in epoch milliseconds
     * @param author the author concept
     * @param module the module concept
     * @param path   the path concept
     * @return the STAMP's UUID
     */
    public static UUID stamp(UUID status, long time, UUID author, UUID module, UUID path) {
        return t5(STAMP_NAMESPACE, status + "|" + time + "|" + author + "|" + module + "|" + path);
    }

    /**
     * The 16 bytes of a UUID, most significant first.
     *
     * @param uuid the UUID
     * @return its bytes
     */
    public static byte[] raw(UUID uuid) {
        return ByteBuffer.allocate(16)
                .putLong(uuid.getMostSignificantBits())
                .putLong(uuid.getLeastSignificantBits())
                .array();
    }

    /**
     * Writes a protobuf public id in the form a kourier file uses: UUID words, never text and
     * never a sequence.
     *
     * @param uuids the UUIDs of the public id
     * @return the protobuf public id
     */
    public static PublicId pb(UUID... uuids) {
        PublicId.Builder builder = PublicId.newBuilder();
        for (UUID uuid : uuids) {
            builder.addUuidBits(uuid.getMostSignificantBits());
            builder.addUuidBits(uuid.getLeastSignificantBits());
        }
        return builder.build();
    }

    /**
     * Reads the UUIDs of a protobuf public id, sorted by their bytes. Text and word forms both
     * read; a sequence reference has no meaning in a kourier file and is refused.
     *
     * @param publicId the protobuf public id
     * @return its UUIDs, sorted
     * @throws KourierException if the public id carries no UUID
     */
    public static List<UUID> uuids(PublicId publicId) {
        List<UUID> result = new ArrayList<>();
        for (int i = 0; i + 1 < publicId.getUuidBitsCount(); i += 2) {
            result.add(new UUID(publicId.getUuidBits(i), publicId.getUuidBits(i + 1)));
        }
        for (String text : publicId.getUuidsList()) {
            result.add(UUID.fromString(text));
        }
        if (result.isEmpty()) {
            throw new KourierException("A public id in a kourier file must carry its UUIDs.");
        }
        result.sort((a, b) -> Arrays.compareUnsigned(raw(a), raw(b)));
        return result;
    }

    /**
     * The first UUID of a protobuf public id, in byte order.
     *
     * @param publicId the protobuf public id
     * @return its least UUID
     */
    public static UUID uuid(PublicId publicId) {
        return uuids(publicId).getFirst();
    }

    /**
     * A message digest by name.
     *
     * @param algorithm the algorithm name
     * @return the digest
     */
    public static MessageDigest digest(String algorithm) {
        try {
            return MessageDigest.getInstance(algorithm);
        } catch (NoSuchAlgorithmException e) {
            throw new KourierException("No " + algorithm + " on this JDK.", e);
        }
    }
}
