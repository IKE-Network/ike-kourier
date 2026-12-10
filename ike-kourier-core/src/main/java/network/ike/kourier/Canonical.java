package network.ike.kourier;

import dev.ikm.tinkar.schema.ConceptChronology;
import dev.ikm.tinkar.schema.DiTree;
import dev.ikm.tinkar.schema.Field;
import dev.ikm.tinkar.schema.IntToIntMap;
import dev.ikm.tinkar.schema.PublicId;
import dev.ikm.tinkar.schema.SemanticChronology;
import dev.ikm.tinkar.schema.StampVersion;
import dev.ikm.tinkar.schema.TinkarMsg;
import dev.ikm.tinkar.schema.Vertex;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * The canonical bytes of a commit and the two hashes over them.
 *
 * <p>Protobuf does not promise one byte form for one message, and a public id reads the same
 * whether it is written as text or as words. So the hash is never taken over protobuf bytes.
 * It is taken over the encoding this class defines, which depends only on the values.
 *
 * <p>The encoding: integers are big-endian; a UUID is its 16 bytes; a byte string is a 32-bit
 * length and the bytes; text is its UTF-8 bytes as a byte string; a public id is a 32-bit count
 * and its UUIDs sorted by their bytes as unsigned values. A field is one tag byte, the number
 * of its member in the protobuf {@code Field} message, and the value.
 */
public final class Canonical {

    /** The first bytes of the content hash input. */
    public static final String CONTENT_DOMAIN = "IKE-KOURIER-CONTENT-V0\0";
    /** The first bytes of the commit hash input. */
    public static final String COMMIT_DOMAIN = "IKE-KOURIER-COMMIT-V0\0";
    /** The first bytes of the signed message. */
    public static final String SIGNATURE_DOMAIN = "IKE-KOURIER-SIGNATURE-V0\0";

    private static final int RECORD_CONCEPT = 1;
    private static final int RECORD_SEMANTIC = 2;

    private Canonical() {
    }

    /**
     * The sort key of a record: the canonical bytes of its component's public id.
     *
     * @param record a concept or semantic chronology message
     * @return the canonical bytes of the component's public id
     */
    public static byte[] sortKey(TinkarMsg record) {
        return switch (record.getValueCase()) {
            case CONCEPT_CHRONOLOGY -> publicId(record.getConceptChronology().getPublicId());
            case SEMANTIC_CHRONOLOGY -> publicId(record.getSemanticChronology().getPublicId());
            default -> throw new KourierException(
                    "A commit writes concepts and semantics only, not " + record.getValueCase());
        };
    }

    /**
     * The content hash of a commit: SHA-256 over the domain text, the record count and the
     * canonical bytes of each record, in the order of their sort keys. The commit's seal is not
     * among the records.
     *
     * @param records the commit's concept and semantic chronology messages, seal excluded
     * @return the 32 byte content hash
     */
    public static byte[] contentHash(List<TinkarMsg> records) {
        List<TinkarMsg> sorted = new ArrayList<>(records);
        sorted.sort((a, b) -> Arrays.compareUnsigned(sortKey(a), sortKey(b)));
        Out out = new Out();
        out.raw(CONTENT_DOMAIN.getBytes(StandardCharsets.US_ASCII));
        out.int32(sorted.size());
        for (TinkarMsg record : sorted) {
            out.raw(record(record));
        }
        return sha256(out.bytes());
    }

    /**
     * The commit hash: SHA-256 over the domain text, the kourier's UUID, the STAMP's UUID and
     * five values, each prior commit's STAMP UUID and commit hash, and the content hash.
     *
     * @param kourier     the kourier's UUID
     * @param stampId     the commit's STAMP UUID
     * @param stamp       the commit's STAMP values
     * @param priors      the STAMP UUIDs of the prior commits, in seal order
     * @param priorHashes the commit hashes of the prior commits, in the same order
     * @param contentHash the commit's content hash
     * @return the 32 byte commit hash
     */
    public static byte[] commitHash(UUID kourier, UUID stampId, StampVersion stamp,
                                    List<UUID> priors, List<byte[]> priorHashes, byte[] contentHash) {
        if (priors.size() != priorHashes.size()) {
            throw new KourierException("Each prior commit needs its hash.");
        }
        Out out = new Out();
        out.raw(COMMIT_DOMAIN.getBytes(StandardCharsets.US_ASCII));
        out.uuid(kourier);
        out.uuid(stampId);
        out.raw(publicId(stamp.getStatusPublicId()));
        out.int64(stamp.getTime());
        out.raw(publicId(stamp.getAuthorPublicId()));
        out.raw(publicId(stamp.getModulePublicId()));
        out.raw(publicId(stamp.getPathPublicId()));
        out.int32(priors.size());
        for (int i = 0; i < priors.size(); i++) {
            out.uuid(priors.get(i));
            out.raw(priorHashes.get(i));
        }
        out.raw(contentHash);
        return sha256(out.bytes());
    }

    /**
     * The message a service signs: the domain text and the commit hash.
     *
     * @param commitHash the commit hash
     * @return the bytes to sign
     */
    public static byte[] signedMessage(byte[] commitHash) {
        Out out = new Out();
        out.raw(SIGNATURE_DOMAIN.getBytes(StandardCharsets.US_ASCII));
        out.raw(commitHash);
        return out.bytes();
    }

    /**
     * The canonical bytes of one record of a commit.
     *
     * @param record a concept or semantic chronology message with exactly one version
     * @return the record's canonical bytes
     */
    public static byte[] record(TinkarMsg record) {
        Out out = new Out();
        switch (record.getValueCase()) {
            case CONCEPT_CHRONOLOGY -> {
                ConceptChronology concept = record.getConceptChronology();
                out.int8(RECORD_CONCEPT);
                out.raw(publicId(concept.getPublicId()));
            }
            case SEMANTIC_CHRONOLOGY -> {
                SemanticChronology semantic = record.getSemanticChronology();
                if (semantic.getSemanticVersionsCount() != 1) {
                    throw new KourierException("A commit writes exactly one version of a semantic.");
                }
                out.int8(RECORD_SEMANTIC);
                out.raw(publicId(semantic.getPublicId()));
                out.raw(publicId(semantic.getPatternForSemanticPublicId()));
                out.raw(publicId(semantic.getReferencedComponentPublicId()));
                List<Field> fields = semantic.getSemanticVersions(0).getFieldsList();
                out.int32(fields.size());
                for (Field field : fields) {
                    field(out, field);
                }
            }
            default -> throw new KourierException(
                    "A commit writes concepts and semantics only, not " + record.getValueCase());
        }
        return out.bytes();
    }

    /**
     * The canonical bytes of a public id: a count and the UUIDs sorted by their bytes.
     *
     * @param publicId the protobuf public id, in text or word form
     * @return the canonical bytes
     */
    public static byte[] publicId(PublicId publicId) {
        List<UUID> uuids = Ids.uuids(publicId);
        Out out = new Out();
        out.int32(uuids.size());
        for (UUID uuid : uuids) {
            out.uuid(uuid);
        }
        return out.bytes();
    }

    private static void field(Out out, Field field) {
        out.int8(field.getValueCase().getNumber());
        switch (field.getValueCase()) {
            case STRING_VALUE -> out.blob(field.getStringValue().getBytes(StandardCharsets.UTF_8));
            case BOOLEAN_VALUE -> out.int8(field.getBooleanValue() ? 1 : 0);
            case INT_VALUE -> out.int32(field.getIntValue());
            case FLOAT_VALUE -> out.int32(Float.floatToIntBits(field.getFloatValue()));
            case BYTES_VALUE -> out.blob(field.getBytesValue().toByteArray());
            case TIME_VALUE -> out.int64(field.getTimeValue());
            case LONG -> out.int64(field.getLong().getValue());
            case PUBLIC_ID -> out.raw(publicId(field.getPublicId()));
            case PUBLIC_IDS -> {
                out.int32(field.getPublicIds().getPublicIdsCount());
                for (PublicId id : field.getPublicIds().getPublicIdsList()) {
                    out.raw(publicId(id));
                }
            }
            case PUBLIC_IDSET -> {
                List<byte[]> members = new ArrayList<>();
                for (PublicId id : field.getPublicIdset().getPublicIdsList()) {
                    members.add(publicId(id));
                }
                members.sort(Arrays::compareUnsigned);
                out.int32(members.size());
                for (byte[] member : members) {
                    out.raw(member);
                }
            }
            case BIG_DECIMAL -> {
                out.int32(field.getBigDecimal().getScale());
                out.int32(field.getBigDecimal().getPrecision());
                out.blob(field.getBigDecimal().getValue().getBytes(StandardCharsets.UTF_8));
            }
            case OBJECT_ARRAY -> {
                out.int32(field.getObjectArray().getValuesCount());
                for (Field element : field.getObjectArray().getValuesList()) {
                    field(out, element);
                }
            }
            case DI_TREE -> tree(out, field.getDiTree());
            default -> throw new KourierException(
                    "Field type " + field.getValueCase() + " has no canonical form in v0.");
        }
    }

    private static void tree(Out out, DiTree tree) {
        int count = tree.getVerticesCount();
        int[] predecessor = new int[count];
        Arrays.fill(predecessor, -1);
        for (IntToIntMap entry : tree.getPredecessorMapList()) {
            predecessor[entry.getSource()] = entry.getTarget();
        }
        out.int32(count);
        for (int i = 0; i < count; i++) {
            Vertex vertex = tree.getVertices(i);
            if (vertex.getIndex() != i) {
                throw new KourierException("A tree's vertices are listed in index order.");
            }
            out.uuid(new UUID(vertex.getVertexUuid().getMostSignificantBits(),
                    vertex.getVertexUuid().getLeastSignificantBits()));
            out.raw(publicId(vertex.getMeaningPublicId()));
            List<byte[]> properties = new ArrayList<>();
            for (Vertex.Property property : vertex.getPropertiesList()) {
                Out one = new Out();
                one.raw(publicId(property.getPublicId()));
                field(one, property.getField());
                properties.add(one.bytes());
            }
            properties.sort(Arrays::compareUnsigned);
            out.int32(properties.size());
            for (byte[] property : properties) {
                out.raw(property);
            }
            out.int32(predecessor[i]);
        }
        out.int32(tree.getRoot());
    }

    private static byte[] sha256(byte[] bytes) {
        MessageDigest digest = Ids.digest("SHA-256");
        return digest.digest(bytes);
    }

    /** A byte sink that cannot fail. */
    private static final class Out {
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private final DataOutputStream data = new DataOutputStream(buffer);

        void int8(int value) {
            try {
                data.writeByte(value);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }

        void int32(int value) {
            try {
                data.writeInt(value);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }

        void int64(long value) {
            try {
                data.writeLong(value);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }

        void raw(byte[] bytes) {
            buffer.writeBytes(bytes);
        }

        void uuid(UUID uuid) {
            raw(Ids.raw(uuid));
        }

        void blob(byte[] bytes) {
            int32(bytes.length);
            raw(bytes);
        }

        byte[] bytes() {
            return buffer.toByteArray();
        }
    }
}
