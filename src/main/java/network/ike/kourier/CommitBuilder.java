package network.ike.kourier;

import com.google.protobuf.ByteString;
import dev.ikm.tinkar.schema.ConceptChronology;
import dev.ikm.tinkar.schema.ConceptVersion;
import dev.ikm.tinkar.schema.DiTree;
import dev.ikm.tinkar.schema.Field;
import dev.ikm.tinkar.schema.PublicId;
import dev.ikm.tinkar.schema.PublicIdList;
import dev.ikm.tinkar.schema.PublicIdSet;
import dev.ikm.tinkar.schema.SemanticChronology;
import dev.ikm.tinkar.schema.SemanticVersion;
import dev.ikm.tinkar.schema.StampChronology;
import dev.ikm.tinkar.schema.StampVersion;
import dev.ikm.tinkar.schema.TinkarMsg;

import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Builds one commit: the STAMP, the versions written with it, and the seal.
 *
 * <p>A station uses one builder for one bundle. Nothing of the bundle exists for anyone else
 * until {@link #seal(StationKey)} returns the finished commit.
 */
public final class CommitBuilder {

    private final UUID kourier;
    private final UUID stampId;
    private final StampChronology stamp;
    private final List<Commit> priors;
    private final List<TinkarMsg> records = new ArrayList<>();
    private final Set<UUID> written = new HashSet<>();

    /**
     * Starts a commit on a kourier, active, on the development path.
     *
     * @param kourier the kourier's UUID
     * @param author  the authoring station's concept UUID
     * @param module  the module's concept UUID
     * @param time    the commit time in epoch milliseconds, later than every prior commit's
     * @param priors  the commits this one is written after: none for the launch commit
     */
    public CommitBuilder(UUID kourier, UUID author, UUID module, long time, List<Commit> priors) {
        this.kourier = kourier;
        this.priors = List.copyOf(priors);
        for (Commit prior : priors) {
            if (prior.time() >= time) {
                throw new KourierException("A commit is later than each of its prior commits.");
            }
        }
        this.stampId = Ids.stamp(Ids.ACTIVE_STATE, time, author, module, Ids.DEVELOPMENT_PATH);
        this.stamp = StampChronology.newBuilder()
                .setPublicId(Ids.pb(stampId))
                .setFirstStampVersion(StampVersion.newBuilder()
                        .setStatusPublicId(Ids.pb(Ids.ACTIVE_STATE))
                        .setAuthorPublicId(Ids.pb(author))
                        .setModulePublicId(Ids.pb(module))
                        .setPathPublicId(Ids.pb(Ids.DEVELOPMENT_PATH))
                        .setTime(time))
                .build();
    }

    /**
     * The identity of the commit being built.
     *
     * @return the STAMP's UUID
     */
    public UUID stampId() {
        return stampId;
    }

    /**
     * Writes a concept version: the concept exists and is active as of this commit.
     *
     * @param id the concept's UUID
     * @return this builder
     */
    public CommitBuilder concept(UUID id) {
        once(id);
        records.add(TinkarMsg.newBuilder().setConceptChronology(ConceptChronology.newBuilder()
                .setPublicId(Ids.pb(id))
                .addConceptVersions(ConceptVersion.newBuilder()
                        .setStampChronologyPublicId(Ids.pb(stampId)))).build());
        return this;
    }

    /**
     * Writes one version of a semantic of a proposed pattern.
     *
     * @param id                  the semantic's UUID
     * @param pattern             the pattern
     * @param referencedComponent the UUID of the component the semantic is on
     * @param values              one value for each field of the pattern, in order: a
     *                            {@code String}, a {@code UUID}, a {@code List<UUID>}, a
     *                            {@code Set<UUID>}, a {@code DiTree}, a {@code Long}, a
     *                            {@code Float}, a {@code Boolean}, an {@code Instant} or a
     *                            {@code byte[]}, as the field's type requires
     * @return this builder
     */
    public CommitBuilder semantic(UUID id, KourierPattern pattern, UUID referencedComponent, Object... values) {
        once(id);
        records.add(TinkarMsg.newBuilder()
                .setSemanticChronology(chronology(id, pattern, referencedComponent, values)).build());
        return this;
    }

    /**
     * Finishes the commit: computes the content hash and the commit hash, signs the commit hash
     * with the author station's key and writes the seal.
     *
     * @param key the author station's key, with its private half
     * @return the finished commit
     */
    public Commit seal(StationKey key) {
        UUID author = Ids.uuid(stamp.getFirstStampVersion().getAuthorPublicId());
        if (!author.equals(key.station())) {
            throw new KourierException("A commit is signed with its author station's key.");
        }
        List<UUID> priorIds = new ArrayList<>();
        List<byte[]> priorHashes = new ArrayList<>();
        ByteArrayOutputStream joined = new ByteArrayOutputStream();
        for (Commit prior : priors) {
            priorIds.add(prior.id());
            priorHashes.add(prior.hash());
            joined.writeBytes(prior.hash());
        }
        byte[] contentHash = Canonical.contentHash(records);
        byte[] commitHash = Canonical.commitHash(kourier, stampId, stamp.getFirstStampVersion(),
                priorIds, priorHashes, contentHash);
        SemanticChronology seal = chronology(sealId(kourier, stampId), KourierPattern.COMMIT_SEAL, kourier,
                stampId, priorIds, joined.toByteArray(), KourierTerm.SHA_256_HASH.id(), contentHash,
                commitHash, KourierTerm.ED25519_SIGNATURE.id(), key.keySemantic(), key.sign(commitHash));
        return new Commit(stamp, records, seal);
    }

    /**
     * The UUID of a commit's seal semantic: derived from the kourier and the STAMP, so that the
     * same commit has the same seal on every node.
     *
     * @param kourier the kourier's UUID
     * @param stampId the commit's STAMP UUID
     * @return the seal semantic's UUID
     */
    public static UUID sealId(UUID kourier, UUID stampId) {
        return Ids.t5(kourier, "commit-seal|" + stampId);
    }

    /**
     * Converts a Java value to the protobuf field of a type.
     *
     * @param type  the field's data type
     * @param value the value
     * @return the protobuf field
     * @throws KourierException if the value is not of the Java type the field type requires
     */
    @SuppressWarnings("unchecked")
    public static Field field(FieldType type, Object value) {
        try {
            Field.Builder field = Field.newBuilder();
            switch (type) {
                case STRING -> field.setStringValue((String) value);
                case CONCEPT, COMPONENT -> field.setPublicId(Ids.pb((UUID) value));
                case ID_LIST -> field.setPublicIds(PublicIdList.newBuilder().addAllPublicIds(ids((List<UUID>) value)));
                case ID_SET -> {
                    List<UUID> sorted = new ArrayList<>((Set<UUID>) value);
                    sorted.sort((a, b) -> Arrays.compareUnsigned(Ids.raw(a), Ids.raw(b)));
                    field.setPublicIdset(PublicIdSet.newBuilder().addAllPublicIds(ids(sorted)));
                }
                case DITREE -> field.setDiTree((DiTree) value);
                case LONG -> field.setLong(dev.ikm.tinkar.schema.Long.newBuilder().setValue((Long) value));
                case FLOAT -> field.setFloatValue((Float) value);
                case BOOLEAN -> field.setBooleanValue((Boolean) value);
                case INSTANT -> field.setTimeValue(((Instant) value).toEpochMilli());
                case BYTE_ARRAY -> field.setBytesValue(ByteString.copyFrom((byte[]) value));
            }
            return field.build();
        } catch (ClassCastException | NullPointerException e) {
            throw new KourierException("A " + type + " field cannot take the value " + value, e);
        }
    }

    private SemanticChronology chronology(UUID id, KourierPattern pattern, UUID referencedComponent,
                                          Object... values) {
        List<KourierPattern.FieldSpec> specs = pattern.fields();
        if (values.length != specs.size()) {
            throw new KourierException(pattern.patternName() + " has " + specs.size() + " fields, not "
                    + values.length);
        }
        SemanticVersion.Builder version = SemanticVersion.newBuilder()
                .setStampChronologyPublicId(Ids.pb(stampId));
        for (int i = 0; i < values.length; i++) {
            version.addFields(field(specs.get(i).type(), values[i]));
        }
        return SemanticChronology.newBuilder()
                .setPublicId(Ids.pb(id))
                .setReferencedComponentPublicId(Ids.pb(referencedComponent))
                .setPatternForSemanticPublicId(Ids.pb(pattern.id()))
                .addSemanticVersions(version)
                .build();
    }

    private void once(UUID id) {
        if (!written.add(id)) {
            throw new KourierException("A commit writes one version of a component, not two: " + id);
        }
    }

    private static List<PublicId> ids(Collection<UUID> uuids) {
        List<PublicId> result = new ArrayList<>();
        for (UUID uuid : uuids) {
            result.add(Ids.pb(uuid));
        }
        return result;
    }
}
