package network.ike.kourier;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.UUID;

/**
 * Keeps a field's content confidential at rest: the content is encrypted once with a content
 * key, and the content key is granted to each service that may read it.
 *
 * <p>The content is encrypted with AES-256 in GCM mode. A grant wraps the content key for one
 * service: an X25519 agreement between a one-time key and the service's encryption key, HKDF
 * with SHA-256 over the shared secret, and AES-256-GCM over the content key. All of it is in the
 * JDK.
 */
public final class ContentCrypto {

    /** The text bound into every grant's key derivation. */
    public static final String GRANT_DOMAIN = "IKE-KOURIER-GRANT-V0\0";

    /** The text bound into the nonce of every encrypted text field. */
    public static final String FIELD_DOMAIN = "IKE-KOURIER-FIELD-V0\0";

    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;

    private ContentCrypto() {
    }

    /**
     * A content key wrapped for one service.
     *
     * @param ephemeralPublicKey the 32 raw bytes of the one-time X25519 public key
     * @param wrappedContentKey  the content key, encrypted for the service
     */
    public record Grant(byte[] ephemeralPublicKey, byte[] wrappedContentKey) {
    }

    /**
     * Makes a new content key.
     *
     * @param random the random source
     * @return 32 random bytes
     */
    public static byte[] newContentKey(SecureRandom random) {
        byte[] key = new byte[32];
        random.nextBytes(key);
        return key;
    }

    /**
     * Encrypts content. The result is a 12 byte nonce, then the ciphertext with its 16 byte tag.
     * The kourier's UUID is bound in, so the result opens on no other kourier.
     *
     * @param contentKey the 32 byte content key
     * @param kourier    the kourier's UUID
     * @param content    the content
     * @param random     the random source for the nonce
     * @return the encrypted content
     */
    public static byte[] encrypt(byte[] contentKey, UUID kourier, byte[] content, SecureRandom random) {
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(nonce);
        out.writeBytes(gcm(Cipher.ENCRYPT_MODE, contentKey, nonce, Ids.raw(kourier), content));
        return out.toByteArray();
    }

    /**
     * Encrypts the text of one field of one semantic, the same bytes every time for the same
     * text. The nonce is the first 12 bytes of HMAC-SHA256 under the content key over the field
     * domain text, the semantic's UUID and the text, so a service that repeats a commit repeats
     * its bytes. The kourier's and the semantic's UUIDs are bound in. Empty text is written as
     * no bytes.
     *
     * @param contentKey the 32 byte content key
     * @param kourier    the kourier's UUID
     * @param semantic   the UUID of the semantic that holds the field
     * @param text       the text
     * @return the encrypted text, or no bytes for empty text
     */
    public static byte[] encryptText(byte[] contentKey, UUID kourier, UUID semantic, String text) {
        if (text.isEmpty()) {
            return new byte[0];
        }
        byte[] plain = text.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream nonceInput = new ByteArrayOutputStream();
        nonceInput.writeBytes(FIELD_DOMAIN.getBytes(StandardCharsets.US_ASCII));
        nonceInput.writeBytes(Ids.raw(semantic));
        nonceInput.writeBytes(plain);
        byte[] nonce = Arrays.copyOf(hmac(contentKey, nonceInput.toByteArray()), NONCE_BYTES);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(nonce);
        out.writeBytes(gcm(Cipher.ENCRYPT_MODE, contentKey, nonce, fieldData(kourier, semantic), plain));
        return out.toByteArray();
    }

    /**
     * Decrypts text that {@link #encryptText} wrote.
     *
     * @param contentKey the 32 byte content key
     * @param kourier    the kourier's UUID
     * @param semantic   the UUID of the semantic that holds the field
     * @param encrypted  the nonce and ciphertext, or no bytes
     * @return the text, empty for no bytes
     * @throws KourierException if the key is wrong or the bytes were changed or moved
     */
    public static String decryptText(byte[] contentKey, UUID kourier, UUID semantic, byte[] encrypted) {
        if (encrypted.length == 0) {
            return "";
        }
        if (encrypted.length < NONCE_BYTES + TAG_BITS / 8) {
            throw new KourierException("Encrypted text is at least a nonce and a tag.");
        }
        return new String(gcm(Cipher.DECRYPT_MODE, contentKey, Arrays.copyOf(encrypted, NONCE_BYTES),
                fieldData(kourier, semantic), Arrays.copyOfRange(encrypted, NONCE_BYTES, encrypted.length)),
                StandardCharsets.UTF_8);
    }

    private static byte[] fieldData(UUID kourier, UUID semantic) {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        data.writeBytes(Ids.raw(kourier));
        data.writeBytes(Ids.raw(semantic));
        return data.toByteArray();
    }

    /**
     * Decrypts content that {@link #encrypt} wrote.
     *
     * @param contentKey the 32 byte content key
     * @param kourier    the kourier's UUID
     * @param encrypted  the nonce and ciphertext
     * @return the content
     * @throws KourierException if the key is wrong or the bytes were changed
     */
    public static byte[] decrypt(byte[] contentKey, UUID kourier, byte[] encrypted) {
        if (encrypted.length < NONCE_BYTES + TAG_BITS / 8) {
            throw new KourierException("Encrypted content is at least a nonce and a tag.");
        }
        byte[] nonce = Arrays.copyOf(encrypted, NONCE_BYTES);
        byte[] ciphertext = Arrays.copyOfRange(encrypted, NONCE_BYTES, encrypted.length);
        return gcm(Cipher.DECRYPT_MODE, contentKey, nonce, Ids.raw(kourier), ciphertext);
    }

    /**
     * Grants a content key to a service.
     *
     * @param contentKey the 32 byte content key
     * @param kourier    the kourier's UUID
     * @param reader     the service's published keys
     * @param random     the random source for the one-time key
     * @return the grant
     */
    public static Grant grant(byte[] contentKey, UUID kourier, ServiceKey reader, SecureRandom random) {
        KeyPair oneTime = ServiceKey.x25519Pair(random);
        byte[] ephemeral = ServiceKey.raw(oneTime.getPublic());
        byte[] wrapKey = wrapKey(agree(oneTime.getPrivate(), reader.encryptionPublicKey()), ephemeral, kourier,
                reader);
        return new Grant(ephemeral, gcm(Cipher.ENCRYPT_MODE, wrapKey, new byte[NONCE_BYTES], null, contentKey));
    }

    /**
     * Opens a grant with the service's encryption private key.
     *
     * @param grant   the grant
     * @param kourier the kourier's UUID
     * @param reader  the service's keys, with the encryption private key
     * @return the 32 byte content key
     * @throws KourierException if the grant is not for this service and kourier
     */
    public static byte[] open(Grant grant, UUID kourier, ServiceKey reader) {
        if (reader.encryptionPrivateKey() == null) {
            throw new KourierException("This service key cannot open a grant.");
        }
        byte[] wrapKey = wrapKey(agree(reader.encryptionPrivateKey(), grant.ephemeralPublicKey()),
                grant.ephemeralPublicKey(), kourier, reader);
        return gcm(Cipher.DECRYPT_MODE, wrapKey, new byte[NONCE_BYTES], null, grant.wrappedContentKey());
    }

    private static byte[] agree(java.security.PrivateKey mine, byte[] theirRawPublicKey) {
        try {
            KeyAgreement agreement = KeyAgreement.getInstance("X25519");
            agreement.init(mine);
            agreement.doPhase(ServiceKey.x25519(theirRawPublicKey), true);
            return agreement.generateSecret();
        } catch (GeneralSecurityException e) {
            throw new KourierException("Key agreement failed.", e);
        }
    }

    /** HKDF with SHA-256, one output block: the salt is both public keys, the info names the grant. */
    private static byte[] wrapKey(byte[] sharedSecret, byte[] ephemeral, UUID kourier, ServiceKey reader) {
        ByteArrayOutputStream salt = new ByteArrayOutputStream();
        salt.writeBytes(ephemeral);
        salt.writeBytes(reader.encryptionPublicKey());
        ByteArrayOutputStream info = new ByteArrayOutputStream();
        info.writeBytes(GRANT_DOMAIN.getBytes(StandardCharsets.US_ASCII));
        info.writeBytes(Ids.raw(kourier));
        info.writeBytes(Ids.raw(reader.service()));
        info.write(1);
        return hmac(hmac(salt.toByteArray(), sharedSecret), info.toByteArray());
    }

    private static byte[] hmac(byte[] key, byte[] message) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(message);
        } catch (GeneralSecurityException e) {
            throw new KourierException("HMAC failed.", e);
        }
    }

    private static byte[] gcm(int mode, byte[] key, byte[] nonce, byte[] associated, byte[] input) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, nonce));
            if (associated != null) {
                cipher.updateAAD(associated);
            }
            return cipher.doFinal(input);
        } catch (GeneralSecurityException e) {
            throw new KourierException("The content could not be " + (mode == Cipher.ENCRYPT_MODE
                    ? "encrypted." : "opened: the key is wrong or the bytes were changed."), e);
        }
    }
}
