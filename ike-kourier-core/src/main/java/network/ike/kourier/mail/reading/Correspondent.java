package network.ike.kourier.mail.reading;

import java.util.Objects;

/**
 * A person or mailbox a message's header names.
 *
 * @param name    the name the header gives beside the address, empty when it gives none
 * @param address the mail address, or the header's text as written when no address could be read
 */
public record Correspondent(String name, String address) {

    /**
     * Checks both values are present.
     *
     * @param name    the name
     * @param address the address
     */
    public Correspondent {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(address, "address");
    }
}
