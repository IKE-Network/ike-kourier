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
import network.ike.kourier.ServiceKey;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Writes the Tinkar messages that publish a service's public keys: one semantic of the
 * {@link KourierPattern#SERVICE_KEY Service key pattern} on the service concept for each key,
 * whose Prior service keys field names the key it replaces.
 *
 * <p>Only the public halves are written. The messages are what the owner adds to a station's
 * registry file, and what a service writes in a commit signed with its old key when it rotates.
 */
public final class ServiceKeyPublication {

    private ServiceKeyPublication() {
    }

    /**
     * The Service key semantics a key replaces: the one before it in the service's history, or
     * none for the service's first key.
     *
     * @param history the service's keys, oldest first, as {@link FileKeyVault#history(UUID)}
     *                returns them
     * @param key     one of those keys
     * @return the UUID of the Service key semantic the key replaces, or an empty list
     * @throws KourierException if the key is not in the history
     */
    public static List<UUID> priorKeys(List<ServiceKey> history, ServiceKey key) {
        for (int i = 0; i < history.size(); i++) {
            if (history.get(i).keySemantic().equals(key.keySemantic())) {
                return i == 0 ? List.of() : List.of(history.get(i - 1).keySemantic());
            }
        }
        throw new KourierException("Service key " + key.keySemantic() + " is not in the service's history.");
    }

    /**
     * Adds to a commit the Service key semantic that publishes a key. A service that rotates
     * its keys writes the new key this way in a commit it seals with the old key.
     *
     * @param builder   the commit being built
     * @param key       the key to publish; only its public halves are written
     * @param priorKeys the UUIDs of the Service key semantics the key replaces, none for a
     *                  service's first key
     * @return the builder
     */
    public static CommitBuilder write(CommitBuilder builder, ServiceKey key, List<UUID> priorKeys) {
        return builder.semantic(key.keySemantic(), KourierPattern.SERVICE_KEY, key.service(),
                values(key, priorKeys));
    }

    /**
     * The messages that publish every key of one service for a registry file: a STAMP, then one
     * Service key semantic for each key, each naming the key before it as the one it replaces.
     * The STAMP is active, in the Kourier module, on the development path.
     *
     * @param history the service's keys, oldest first, as {@link FileKeyVault#history(UUID)}
     *                returns them
     * @param author  the concept UUID of who publishes the keys, such as the curator service
     * @param time    the publication time in epoch milliseconds
     * @return the STAMP message and the semantic messages, in order
     * @throws KourierException if the history is empty or holds keys of more than one service
     */
    public static List<TinkarMsg> messages(List<ServiceKey> history, UUID author, long time) {
        if (history.isEmpty()) {
            throw new KourierException("A service with no key has nothing to publish.");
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
        UUID service = history.getFirst().service();
        for (ServiceKey key : history) {
            if (!key.service().equals(service)) {
                throw new KourierException("A key history holds the keys of one service.");
            }
            Object[] values = values(key, priorKeys(history, key));
            SemanticVersion.Builder version = SemanticVersion.newBuilder()
                    .setStampChronologyPublicId(Ids.pb(stampId));
            for (int i = 0; i < values.length; i++) {
                version.addFields(CommitBuilder.field(KourierPattern.SERVICE_KEY.fields().get(i).type(), values[i]));
            }
            messages.add(TinkarMsg.newBuilder().setSemanticChronology(SemanticChronology.newBuilder()
                    .setPublicId(Ids.pb(key.keySemantic()))
                    .setReferencedComponentPublicId(Ids.pb(service))
                    .setPatternForSemanticPublicId(Ids.pb(KourierPattern.SERVICE_KEY.id()))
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

    private static Object[] values(ServiceKey key, List<UUID> priorKeys) {
        return new Object[] {KourierTerm.ED25519_SIGNATURE.id(), key.publicKey(),
                KourierTerm.X25519_KEY_AGREEMENT.id(), key.encryptionPublicKey(), List.copyOf(priorKeys)};
    }
}
