package network.ike.kourier.station.app;

import network.ike.kourier.KourierException;
import network.ike.kourier.mail.imap.ImapSettings;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A station's mail file: what is written is what is read, and a value that cannot be is refused. */
class StationMailTest {

    @TempDir
    Path folder;

    private static final String GOOD = """
            account=work
            host=imap.example.net
            user=owner@example.net
            folder.1=INBOX
            since=2026-12-23T10:15:30Z
            """;

    private Path file(String text) throws IOException {
        Path file = folder.resolve("mail.properties");
        Files.writeString(file, text);
        return file;
    }

    @Test
    void aMailFileIsReadBackAsItWasWritten() {
        StationMail mail = new StationMail(new ImapSettings("work", "imap.example.net", 143,
                ImapSettings.Security.STARTTLS, "DOMAIN\\owner",
                List.of("INBOX", "Lists/Entwürfe und mehr", "#shared = x: y"), "Sent Messages"),
                Instant.parse("2026-12-23T10:15:30.250Z"), Duration.ofMinutes(2), "example.keychain");
        Path file = folder.resolve("mail.properties");
        mail.write(file);
        assertEquals(Optional.of(mail), StationMail.read(file));
        // Writing again replaces the file.
        mail.write(file);
        assertEquals(Optional.of(mail), StationMail.read(file));
    }

    @Test
    void aStationWithNoMailFileReadsNoMailboxAndTheLinesLeftOutTakeTheirUsualValues() throws IOException {
        assertEquals(Optional.empty(), StationMail.read(folder.resolve("mail.properties")));

        StationMail mail = StationMail.read(file(GOOD)).orElseThrow();
        assertEquals(new ImapSettings("work", "imap.example.net", 993, ImapSettings.Security.TLS,
                "owner@example.net", List.of("INBOX"), ""), mail.imap());
        assertEquals(StationMail.SCAN_INTERVAL, mail.scanInterval());
        assertEquals(StationMail.KEYCHAIN_SERVICE, mail.keychainService());
    }

    @Test
    void aValueAMailboxCannotHaveIsRefusedWithTheFilesName() throws IOException {
        for (String bad : List.of(
                GOOD.replace("since=2026-12-23T10:15:30Z\n", ""),
                GOOD.replace("since=2026-12-23T10:15:30Z", "since=yesterday"),
                GOOD.replace("folder.1=INBOX\n", ""),
                GOOD + "security=SSL\n",
                GOOD + "port=imap\n",
                GOOD + "scan.seconds=5\n",
                // An unprotected connection is allowed to this machine only.
                GOOD + "security=NONE\n")) {
            Path file = file(bad);
            KourierException refused = assertThrows(KourierException.class, () -> StationMail.read(file), bad);
            assertTrue(refused.getMessage().contains(file.toString()), refused.getMessage());
        }
    }
}
