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
 * A station's Ed25519 key, with the station and the Station key semantic that publishes it.
 *
 * <p>Ed25519 is in the JDK, so the contract adds no cryptography library. A public key travels
 * as its 32 raw bytes and a signature as its 64 bytes, both as RFC 8032 defines them.
 *
 * @param station     the station concept's UUID
 * @param keySemantic the UUID of the Station key semantic that publishes the public key
 * @param publicKey   the 32 raw bytes of the public key
 * @param privateKey  the private key, or {@code null} for a key that only verifies
 */
public record StationKey(UUID station, UUID keySemantic, byte[] publicKey, PrivateKey privateKey) {

    private static final byte[] X509_PREFIX = HexFormat.of().parseHex("302a300506032b6570032100");

    /**
     * The UUID of a station's key semantic, by the key's number: derived from the station's
     * UUID so that every node computes the same one.
     *
     * @param station the station concept's UUID
     * @param number  the key's number, from one, raised at each rotation
     * @return the Station key semantic's UUID
     */
    public static UUID keySemanticId(UUID station, int number) {
        return Ids.t5(station, "station-key|" + number);
    }

    /**
     * Generates a new key for a station from the system's random source.
     *
     * @param station the station concept's UUID
     * @param number  the key's number, from one
     * @return the key, with its private half
     */
    public static StationKey generate(UUID station, int number) {
        return generate(station, number, new SecureRandom());
    }

    /**
     * Derives a key from a seed text, the same key every time. This is for golden test files
     * only: a key whose seed is written down protects nothing.
     *
     * @param station the station concept's UUID
     * @param number  the key's number, from one
     * @param seed    the seed text
     * @return the key, with its private half
     */
    public static StationKey testKeyFromSeed(UUID station, int number, String seed) {
        byte[] bytes = Ids.digest("SHA-256").digest(seed.getBytes(StandardCharsets.UTF_8));
        return generate(station, number, new FixedBytes(bytes));
    }

    /**
     * Wraps a published public key for verification.
     *
     * @param station     the station concept's UUID
     * @param keySemantic the UUID of the Station key semantic
     * @param publicKey   the 32 raw bytes of the public key
     * @return a key that verifies and cannot sign
     */
    public static StationKey verifier(UUID station, UUID keySemantic, byte[] publicKey) {
        if (publicKey.length != 32) {
            throw new KourierException("An Ed25519 public key is 32 bytes.");
        }
        return new StationKey(station, keySemantic, publicKey.clone(), null);
    }

    private static StationKey generate(UUID station, int number, SecureRandom random) {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("Ed25519");
            generator.initialize(255, random);
            KeyPair pair = generator.generateKeyPair();
            byte[] encoded = pair.getPublic().getEncoded();
            byte[] raw = Arrays.copyOfRange(encoded, encoded.length - 32, encoded.length);
            return new StationKey(station, keySemanticId(station, number), raw, pair.getPrivate());
        } catch (GeneralSecurityException e) {
            throw new KourierException("Ed25519 key generation failed.", e);
        }
    }

    /**
     * Signs a commit hash: an Ed25519 signature over the signature domain text and the hash.
     *
     * @param commitHash the commit hash
     * @return the 64 byte signature
     * @throws KourierException if this key has no private half
     */
    public byte[] sign(byte[] commitHash) {
        if (privateKey == null) {
            throw new KourierException("This station key verifies only.");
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
            byte[] encoded = new byte[X509_PREFIX.length + 32];
            System.arraycopy(X509_PREFIX, 0, encoded, 0, X509_PREFIX.length);
            System.arraycopy(publicKey, 0, encoded, X509_PREFIX.length, 32);
            PublicKey key = KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(encoded));
            Signature signature = Signature.getInstance("Ed25519");
            signature.initVerify(key);
            signature.update(Canonical.signedMessage(commitHash));
            return signature.verify(signatureBytes);
        } catch (GeneralSecurityException e) {
            return false;
        }
    }

    /** A random source that returns fixed bytes, for reproducible test keys. */
    private static final class FixedBytes extends SecureRandom {
        private static final long serialVersionUID = 1L;
        private final byte[] bytes;

        FixedBytes(byte[] bytes) {
            this.bytes = bytes;
        }

        @Override
        public void nextBytes(byte[] target) {
            for (int i = 0; i < target.length; i++) {
                target[i] = bytes[i % bytes.length];
            }
        }
    }
}
