package network.ike.kourier.mail.pictures;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SafeSendersTest {

    @TempDir
    Path folder;

    @Test
    void aSenderIsSafeByAddressOrByDomain() throws IOException {
        Path file = folder.resolve("safe-senders.txt");
        SafeSenders senders = SafeSenders.read(file);
        assertEquals(List.of(), senders.entries());

        assertEquals(List.of("lee@example.org", "@example.net"),
                senders.add(List.of("Lee@Example.org", "@example.net", "lee@example.org")));
        senders.write(file);

        SafeSenders read = SafeSenders.read(file);
        assertEquals(List.of("@example.net", "lee@example.org"), read.entries());
        assertTrue(read.has("lee@example.org"));
        assertTrue(read.has(" LEE@example.ORG "));
        assertTrue(read.has("anyone@example.net"));
        assertFalse(read.has("dana@example.org"));
        // A domain entry names that domain, not one that ends like it.
        assertFalse(read.has("anyone@notexample.net"));
        assertFalse(read.has("anyone@mail.example.net"));
        assertFalse(read.has(""));
        assertEquals(List.of("@example.net", "lee@example.org"), Files.readAllLines(file));

        assertEquals(List.of("lee@example.org"), read.remove(List.of("lee@example.org", "dana@example.org")));
        assertFalse(read.has("lee@example.org"));
    }

    @Test
    void theWordsOfAnAddressBooksAnswerAreItsAddresses() {
        assertEquals(List.of("dana@example.org", "lee@example.org", "sam@example.net"),
                SafeSenders.words("dana@example.org, lee@example.org,\nSam Example <sam@example.net>, missing value"));
        assertEquals(List.of(), SafeSenders.words("no addresses here"));
        assertTrue(SafeSenders.entry("not-an-address").isEmpty());
        assertTrue(SafeSenders.entry("two@at@example.org").isEmpty());
        assertTrue(SafeSenders.entry("@nodot").isEmpty());
    }
}
