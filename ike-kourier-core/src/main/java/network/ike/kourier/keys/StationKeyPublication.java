package network.ike.kourier.keys;

import dev.ikm.tinkar.schema.SemanticChronology;
import dev.ikm.tinkar.schema.SemanticVersion;
import dev.ikm.tinkar.schema.StampChronology;
import dev.ikm.tinkar.schema.StampVersion;
import dev.ikm.tinkar.schema.TinkarMsg;
import network.ike.kourier.CommitBuilder;
import network.ike.kourier.Ids;
import network.ike.kourier.KourierException;
import network.ike.kourier.KourierPattern;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.StationKey;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Writes the Tinkar messages that publish a station's public keys: one semantic of the
 * {@link KourierPattern#STATION_KEY Station key pattern} on the station concept for each key,
 * whose Prior station keys field names the key it replaces.
 *
 * <p>Only the public halves are written. The messages are what the owner adds to a node's
 * registry file, and what a station writes in a commit signed with its old key when it rotates.
 */
public final class StationKeyPublication {

    private StationKeyPublication() {
    }

    /**
     * The Station key semantics a key replaces: the one before it in the station's history, or
     * none for the station's first key.
     *
     * @param history the station's keys, oldest first, as {@link FileKeyVault#history(UUID)}
     *                returns them
     * @param key     one of those keys
     * @return the UUID of the Station key semantic the key replaces, or an empty list
     * @throws KourierException if the key is not in the history
     */
    public static List<UUID> priorKeys(List<StationKey> history, StationKey key) {
        for (int i = 0; i < history.size(); i++) {
            if (history.get(i).keySemantic().equals(key.keySemantic())) {
                return i == 0 ? List.of() : List.of(history.get(i - 1).keySemantic());
            }
        }
        throw new KourierException("Station key " + key.keySemantic() + " is not in the station's history.");
    }

    /**
     * Adds to a commit the Station key semantic that publishes a key. A station that rotates
     * its keys writes the new key this way in a commit it seals with the old key.
     *
     * @param builder   the commit being built
     * @param key       the key to publish; only its public halves are written
     * @param priorKeys the UUIDs of the Station key semantics the key replaces, none for a
     *                  station's first key
     * @return the builder
     */
    public static CommitBuilder write(CommitBuilder builder, StationKey key, List<UUID> priorKeys) {
        return builder.semantic(key.keySemantic(), KourierPattern.STATION_KEY, key.station(),
                values(key, priorKeys));
    }

    /**
     * The messages that publish every key of one station for a registry file: a STAMP, then one
     * Station key semantic for each key, each naming the key before it as the one it replaces.
     * The STAMP is active, in the Kourier module, on the development path.
     *
     * @param history the station's keys, oldest first, as {@link FileKeyVault#history(UUID)}
     *                returns them
     * @param author  the concept UUID of who publishes the keys, such as the curator station
     * @param time    the publication time in epoch milliseconds
     * @return the STAMP message and the semantic messages, in order
     * @throws KourierException if the history is empty or holds keys of more than one station
     */
    public static List<TinkarMsg> messages(List<StationKey> history, UUID author, long time) {
        if (history.isEmpty()) {
            throw new KourierException("A station with no key has nothing to publish.");
        }
        UUID module = KourierTerm.KOURIER_MODULE.id();
        UUID stampId = Ids.stamp(Ids.ACTIVE_STATE, time, author, module, Ids.DEVELOPMENT_PATH);
        List<TinkarMsg> messages = new ArrayList<>();
        messages.add(TinkarMsg.newBuilder().setStampChronology(StampChronology.newBuilder()
                .setPublicId(Ids.pb(stampId))
                .setFirstStampVersion(StampVersion.newBuilder()
                        .setStatusPublicId(Ids.pb(Ids.ACTIVE_STATE))
                        .setAuthorPublicId(Ids.pb(author))
                        .setModulePublicId(Ids.pb(module))
                        .setPathPublicId(Ids.pb(Ids.DEVELOPMENT_PATH))
                        .setTime(time))).build());
        UUID station = history.getFirst().station();
        for (StationKey key : history) {
            if (!key.station().equals(station)) {
                throw new KourierException("A key history holds the keys of one station.");
            }
            Object[] values = values(key, priorKeys(history, key));
            SemanticVersion.Builder version = SemanticVersion.newBuilder()
                    .setStampChronologyPublicId(Ids.pb(stampId));
            for (int i = 0; i < values.length; i++) {
                version.addFields(CommitBuilder.field(KourierPattern.STATION_KEY.fields().get(i).type(), values[i]));
            }
            messages.add(TinkarMsg.newBuilder().setSemanticChronology(SemanticChronology.newBuilder()
                    .setPublicId(Ids.pb(key.keySemantic()))
                    .setReferencedComponentPublicId(Ids.pb(station))
                    .setPatternForSemanticPublicId(Ids.pb(KourierPattern.STATION_KEY.id()))
                    .addSemanticVersions(version)).build());
        }
        return messages;
    }

    /**
     * Messages as the bytes of a registry file, or of a part of one: each message
     * length-delimited, in order. Parts may be joined end to end.
     *
     * @param messages the messages
     * @return the bytes
     */
    public static byte[] bytes(List<TinkarMsg> messages) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            for (TinkarMsg message : messages) {
                message.writeDelimitedTo(out);
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return out.toByteArray();
    }

    private static Object[] values(StationKey key, List<UUID> priorKeys) {
        return new Object[] {KourierTerm.ED25519_SIGNATURE.id(), key.publicKey(),
                KourierTerm.X25519_KEY_AGREEMENT.id(), key.encryptionPublicKey(), List.copyOf(priorKeys)};
    }
}
