package network.ike.kourier;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.UUID;

/**
 * A service's keys, with the service and the Service key semantic that publishes them: an
 * Ed25519 key that signs its commits and an X25519 key that content keys are granted to.
 *
 * <p>Both algorithms are in the JDK, so the contract adds no cryptography library. A public key
 * travels as its 32 raw bytes and a signature as its 64 bytes, as RFC 8032 and RFC 7748 define
 * them.
 *
 * @param service              the service concept's UUID
 * @param keySemantic          the UUID of the Service key semantic that publishes the public keys
 * @param publicKey            the 32 raw bytes of the Ed25519 public key
 * @param privateKey           the Ed25519 private key, or {@code null} for a key that only
 *                             verifies
 * @param encryptionPublicKey  the 32 raw bytes of the X25519 public key
 * @param encryptionPrivateKey the X25519 private key, or {@code null} for a key that cannot open
 *                             a grant
 */
public record ServiceKey(UUID service, UUID keySemantic, byte[] publicKey, PrivateKey privateKey,
                         byte[] encryptionPublicKey, PrivateKey encryptionPrivateKey) {

    private static final byte[] ED25519_PREFIX = HexFormat.of().parseHex("302a300506032b6570032100");
    private static final byte[] X25519_PREFIX = HexFormat.of().parseHex("302a300506032b656e032100");

    /**
     * The UUID of a service's key semantic, by the key's number: derived from the service's
     * UUID so that every station computes the same one.
     *
     * @param service the service concept's UUID
     * @param number  the key's number, from one, raised at each rotation
     * @return the Service key semantic's UUID
     */
    public static UUID keySemanticId(UUID service, int number) {
        return Ids.t5(service, "service-key|" + number);
    }

    /**
     * Generates new keys for a service from the system's random source.
     *
     * @param service the service concept's UUID
     * @param number  the key's number, from one
     * @return the keys, with their private halves
     */
    public static ServiceKey generate(UUID service, int number) {
        return generate(service, number, new SecureRandom());
    }

    /**
     * Derives keys from a seed text, the same keys every time. This is for golden test files
     * only: a key whose seed is written down protects nothing.
     *
     * @param service the service concept's UUID
     * @param number  the key's number, from one
     * @param seed    the seed text
     * @return the keys, with their private halves
     */
    public static ServiceKey testKeyFromSeed(UUID service, int number, String seed) {
        return generate(service, number, testRandom(seed));
    }

    /**
     * A random source that returns the same bytes every time for the same seed text. This is
     * for golden test files only.
     *
     * @param seed the seed text
     * @return the reproducible random source
     */
    public static SecureRandom testRandom(String seed) {
        return new SeededRandom(seed.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Wraps published public keys for verifying and for granting.
     *
     * @param service             the service concept's UUID
     * @param keySemantic         the UUID of the Service key semantic
     * @param publicKey           the 32 raw bytes of the Ed25519 public key
     * @param encryptionPublicKey the 32 raw bytes of the X25519 public key
     * @return keys that verify and can be granted to, and cannot sign or open
     */
    public static ServiceKey published(UUID service, UUID keySemantic, byte[] publicKey,
                                       byte[] encryptionPublicKey) {
        if (publicKey.length != 32 || encryptionPublicKey.length != 32) {
            throw new KourierException("An Ed25519 or X25519 public key is 32 bytes.");
        }
        return new ServiceKey(service, keySemantic, publicKey.clone(), null, encryptionPublicKey.clone(), null);
    }

    private static ServiceKey generate(UUID service, int number, SecureRandom random) {
        try {
            KeyPairGenerator signing = KeyPairGenerator.getInstance("Ed25519");
            signing.initialize(255, random);
            KeyPair signingPair = signing.generateKeyPair();
            KeyPair encryptionPair = x25519Pair(random);
            return new ServiceKey(service, keySemanticId(service, number),
                    raw(signingPair.getPublic()), signingPair.getPrivate(),
                    raw(encryptionPair.getPublic()), encryptionPair.getPrivate());
        } catch (GeneralSecurityException e) {
            throw new KourierException("Key generation failed.", e);
        }
    }

    /**
     * Generates an X25519 key pair.
     *
     * @param random the random source
     * @return the key pair
     */
    static KeyPair x25519Pair(SecureRandom random) {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("X25519");
            generator.initialize(255, random);
            return generator.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new KourierException("Key generation failed.", e);
        }
    }

    /**
     * The 32 raw bytes of an Ed25519 or X25519 public key.
     *
     * @param key the public key
     * @return its raw bytes
     */
    static byte[] raw(PublicKey key) {
        byte[] encoded = key.getEncoded();
        return Arrays.copyOfRange(encoded, encoded.length - 32, encoded.length);
    }

    /**
     * Rebuilds an X25519 public key from its raw bytes.
     *
     * @param rawKey the 32 raw bytes
     * @return the public key
     */
    static PublicKey x25519(byte[] rawKey) {
        return publicKey("X25519", X25519_PREFIX, rawKey);
    }

    private static PublicKey publicKey(String algorithm, byte[] prefix, byte[] rawKey) {
        try {
            byte[] encoded = new byte[prefix.length + 32];
            System.arraycopy(prefix, 0, encoded, 0, prefix.length);
            System.arraycopy(rawKey, 0, encoded, prefix.length, 32);
            return KeyFactory.getInstance(algorithm).generatePublic(new X509EncodedKeySpec(encoded));
        } catch (GeneralSecurityException e) {
            throw new KourierException("Not a valid " + algorithm + " public key.", e);
        }
    }

    /**
     * Signs a commit hash: an Ed25519 signature over the signature domain text and the hash.
     *
     * @param commitHash the commit hash
     * @return the 64 byte signature
     * @throws KourierException if these keys have no signing private key
     */
    public byte[] sign(byte[] commitHash) {
        if (privateKey == null) {
            throw new KourierException("This service key verifies only.");
        }
        try {
            Signature signature = Signature.getInstance("Ed25519");
            signature.initSign(privateKey);
            signature.update(Canonical.signedMessage(commitHash));
            return signature.sign();
        } catch (GeneralSecurityException e) {
            throw new KourierException("Signing failed.", e);
        }
    }

    /**
     * Checks a signature over a commit hash.
     *
     * @param commitHash     the commit hash
     * @param signatureBytes the signature
     * @return true when the signature is this key's signature of the hash
     */
    public boolean verify(byte[] commitHash, byte[] signatureBytes) {
        try {
            Signature signature = Signature.getInstance("Ed25519");
            signature.initVerify(publicKey("Ed25519", ED25519_PREFIX, publicKey));
            signature.update(Canonical.signedMessage(commitHash));
            return signature.verify(signatureBytes);
        } catch (GeneralSecurityException | KourierException e) {
            return false;
        }
    }

    /** A random source whose bytes follow from a seed: SHA-256 of the seed and a counter. */
    private static final class SeededRandom extends SecureRandom {
        private static final long serialVersionUID = 1L;
        private final byte[] seed;
        private long counter;

        SeededRandom(byte[] seed) {
            this.seed = seed;
        }

        @Override
        public void nextBytes(byte[] target) {
            int filled = 0;
            while (filled < target.length) {
                java.security.MessageDigest digest = Ids.digest("SHA-256");
                digest.update(seed);
                digest.update(Long.toString(counter++).getBytes(StandardCharsets.US_ASCII));
                byte[] block = digest.digest();
                int count = Math.min(block.length, target.length - filled);
                System.arraycopy(block, 0, target, filled, count);
                filled += count;
            }
        }
    }
}
