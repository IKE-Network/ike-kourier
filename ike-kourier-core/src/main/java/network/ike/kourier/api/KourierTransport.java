package network.ike.kourier.api;

import java.io.IOException;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Moves a kourier file to a service's delivery locator. Workstream: scp transport.
 *
 * <p>Delivery is at-least-once. The transport writes the bytes under a temporary name in the
 * destination folder and renames the file to its final name when the write is complete, so a
 * reader never sees part of a file.
 */
public interface KourierTransport {

    /**
     * Delivers a kourier file. Returning normally means the file is at its final name at the
     * locator. It does not mean a service has read it.
     *
     * @param locator     the Delivery locator of the receiving service
     * @param kourier     the kourier's UUID
     * @param headHash    the commit hash of the last head in canonical order
     * @param kourierFile the bytes of the kourier file
     * @throws IOException if the file could not be delivered. The caller may deliver again.
     */
    void deliver(String locator, UUID kourier, byte[] headHash, byte[] kourierFile) throws IOException;

    /**
     * The final name of a delivered file: the kourier's UUID, the first 16 hex digits of the
     * head's commit hash, and the extension. The same content has the same name, so a repeated
     * delivery replaces a file with identical bytes.
     *
     * @param kourier  the kourier's UUID
     * @param headHash the commit hash of the last head in canonical order
     * @return the file name
     */
    static String fileName(UUID kourier, byte[] headHash) {
        return kourier + "." + HexFormat.of().formatHex(headHash, 0, 8) + ".kourier.pb";
    }

    /**
     * The temporary name a file is written under before it is renamed. Readers ignore names
     * that start with a dot.
     *
     * @param finalName the final name
     * @return the temporary name
     */
    static String temporaryName(String finalName) {
        return "." + finalName + ".part";
    }
}
