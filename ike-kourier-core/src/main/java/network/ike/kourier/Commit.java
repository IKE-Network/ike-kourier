package network.ike.kourier;

import dev.ikm.tinkar.schema.Field;
import dev.ikm.tinkar.schema.PublicId;
import dev.ikm.tinkar.schema.SemanticChronology;
import dev.ikm.tinkar.schema.StampChronology;
import dev.ikm.tinkar.schema.StampVersion;
import dev.ikm.tinkar.schema.TinkarMsg;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * One commit on a kourier: one STAMP, every version written with it, and its seal. A commit is
 * one service's bundle. It is whole or it is absent.
 *
 * @param stamp   the commit's STAMP chronology, with one version
 * @param records the concept and semantic chronology messages the commit wrote, each with the
 *                one version that has this STAMP, the seal excluded
 * @param seal    the Commit seal semantic, itself written with this STAMP
 */
public record Commit(StampChronology stamp, List<TinkarMsg> records, SemanticChronology seal) {

    private static final KourierPattern SEAL = KourierPattern.COMMIT_SEAL;

    /**
     * Creates a commit with its records in canonical order.
     *
     * @param stamp   the commit's STAMP chronology
     * @param records the records the commit wrote, the seal excluded
     * @param seal    the Commit seal semantic
     */
    public Commit {
        List<TinkarMsg> sorted = new ArrayList<>(records);
        sorted.sort((a, b) -> Arrays.compareUnsigned(Canonical.sortKey(a), Canonical.sortKey(b)));
        records = List.copyOf(sorted);
    }

    /**
     * The commit's identity: the UUID of its STAMP.
     *
     * @return the STAMP's UUID
     */
    public UUID id() {
        return Ids.uuid(stamp.getPublicId());
    }

    /**
     * The five STAMP values.
     *
     * @return the STAMP version
     */
    public StampVersion stampVersion() {
        return stamp.getFirstStampVersion();
    }

    /**
     * The service that wrote the commit.
     *
     * @return the STAMP author's UUID
     */
    public UUID author() {
        return Ids.uuid(stampVersion().getAuthorPublicId());
    }

    /**
     * When the commit was written.
     *
     * @return the STAMP time, in epoch milliseconds
     */
    public long time() {
        return stampVersion().getTime();
    }

    /**
     * The kourier the commit is on.
     *
     * @return the UUID of the seal's referenced component, the kourier's envelope semantic
     */
    public UUID kourier() {
        return Ids.uuid(seal.getReferencedComponentPublicId());
    }

    /**
     * The commits this one was written after.
     *
     * @return the STAMP UUIDs of the prior commits, in seal order
     */
    public List<UUID> priors() {
        List<UUID> result = new ArrayList<>();
        for (PublicId id : sealField("Prior commits").getPublicIds().getPublicIdsList()) {
            result.add(Ids.uuid(id));
        }
        return result;
    }

    /**
     * The commit hashes of the prior commits, as the seal records them.
     *
     * @return one 32 byte hash for each prior commit, in the same order
     */
    public List<byte[]> priorHashes() {
        byte[] joined = sealField("Prior commit hashes").getBytesValue().toByteArray();
        if (joined.length % 32 != 0) {
            throw new KourierException("Prior commit hashes are 32 bytes each.");
        }
        List<byte[]> result = new ArrayList<>();
        for (int i = 0; i < joined.length; i += 32) {
            result.add(Arrays.copyOfRange(joined, i, i + 32));
        }
        return result;
    }

    /**
     * The content hash the seal records.
     *
     * @return the 32 byte content hash
     */
    public byte[] contentHash() {
        return sealField("Content hash").getBytesValue().toByteArray();
    }

    /**
     * The commit hash the seal records: what the next commit links to.
     *
     * @return the 32 byte commit hash
     */
    public byte[] hash() {
        return sealField("Commit hash").getBytesValue().toByteArray();
    }

    /**
     * The Service key semantic the signature is checked with.
     *
     * @return the key semantic's UUID
     */
    public UUID signingKey() {
        return Ids.uuid(sealField("Signing key").getPublicId());
    }

    /**
     * The author service's signature.
     *
     * @return the 64 byte signature
     */
    public byte[] signature() {
        return sealField("Signature").getBytesValue().toByteArray();
    }

    /**
     * The commit as it is written to a kourier file: the STAMP, the records in canonical order,
     * and the seal last.
     *
     * @return the commit's messages, in file order
     */
    public List<TinkarMsg> messages() {
        List<TinkarMsg> result = new ArrayList<>();
        result.add(TinkarMsg.newBuilder().setStampChronology(stamp).build());
        result.addAll(records);
        result.add(TinkarMsg.newBuilder().setSemanticChronology(seal).build());
        return result;
    }

    private Field sealField(String meaningName) {
        return seal.getSemanticVersions(0).getFields(SEAL.indexOf(meaningName));
    }
}
