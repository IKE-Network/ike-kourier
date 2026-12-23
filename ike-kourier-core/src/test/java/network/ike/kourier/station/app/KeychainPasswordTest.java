package network.ike.kourier.station.app;

import network.ike.kourier.KourierException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Reading a password through the {@code security} command, against a stand-in for that command. */
class KeychainPasswordTest {

    private static final String SERVICE = "network.ike.kourier.mail";
    private static final String ACCOUNT = "owner@example.net";

    @TempDir
    Path folder;

    private KeychainPassword password(StandInKeychain keychain, Duration timeout) {
        return new KeychainPassword(keychain.program(), SERVICE, ACCOUNT, timeout);
    }

    @Test
    void thePasswordIsReadEachTimeItIsAskedForAndOnlyTheLineEndIsTakenOff() throws IOException {
        StandInKeychain keychain = new StandInKeychain(folder);
        KeychainPassword password = password(keychain, Duration.ofSeconds(20));
        assertFalse(password.present());

        keychain.put(SERVICE, ACCOUNT, "abcd efgh  ");
        assertTrue(password.present());
        assertEquals("abcd efgh  ", password.get());

        // A password changed in the Keychain is the one the next sign-in uses.
        keychain.put(SERVICE, ACCOUNT, "ijkl-mnop");
        assertEquals("ijkl-mnop", password.get());
    }

    @Test
    void anItemThatIsNotThereIsAFailureThatSaysHowToPutItThere() throws IOException {
        KeychainPassword password = password(new StandInKeychain(folder), Duration.ofSeconds(20));
        KourierException missing = assertThrows(KourierException.class, password::get);
        assertTrue(missing.getMessage().contains("The Keychain has no password for " + ACCOUNT), missing.getMessage());
        assertTrue(missing.getMessage().contains(
                "security add-generic-password -U -s 'network.ike.kourier.mail' -a 'owner@example.net' -w"),
                missing.getMessage());
    }

    @Test
    void aKeychainThatMayNotBeReadAndOneThatDoesNotAnswerAreFailuresInWords() throws IOException {
        StandInKeychain keychain = new StandInKeychain(folder);
        keychain.put(SERVICE, ACCOUNT, "never-shown-1");
        keychain.refuse(SERVICE, ACCOUNT);
        KourierException refused = assertThrows(KourierException.class,
                password(keychain, Duration.ofSeconds(20))::get);
        assertTrue(refused.getMessage().contains("may not be read from here"), refused.getMessage());
        assertFalse(refused.getMessage().contains("never-shown-1"), refused.getMessage());

        StandInKeychain slow = new StandInKeychain(folder.resolve("slow"));
        slow.put(SERVICE, ACCOUNT, "never-shown-2");
        slow.slow(SERVICE, ACCOUNT);
        KourierException late = assertThrows(KourierException.class,
                password(slow, Duration.ofMillis(300))::get);
        assertTrue(late.getMessage().contains("did not answer"), late.getMessage());
    }

    @Test
    void aCommandThatCannotBeRunIsAFailureAndTheNamesAreQuotedForAShell() {
        KeychainPassword none = new KeychainPassword(folder.resolve("no-such-program").toString(), SERVICE,
                "it's@example.net", Duration.ofSeconds(20));
        KourierException failure = assertThrows(KourierException.class, none::get);
        assertTrue(failure.getMessage().contains("could not be run"), failure.getMessage());
        assertEquals("security add-generic-password -U -s 'network.ike.kourier.mail' -a 'it'\\''s@example.net' -w",
                none.addCommand());
        assertEquals("security delete-generic-password -s 'network.ike.kourier.mail' -a 'it'\\''s@example.net'",
                none.deleteCommand());
    }
}
