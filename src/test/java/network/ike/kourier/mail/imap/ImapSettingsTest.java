package network.ike.kourier.mail.imap;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The checks the IMAP settings make. No test here connects anywhere. */
class ImapSettingsTest {

    @Test
    void anUnprotectedConnectionIsAllowedOnlyToThisMachine() {
        assertThrows(IllegalArgumentException.class, () -> new ImapSettings("example-imap",
                "imap.example.org", 143, ImapSettings.Security.NONE, "owner@example.net", List.of("INBOX"), ""));
        new ImapSettings("example-imap", "localhost", 3143, ImapSettings.Security.NONE, "owner@example.net",
                List.of("INBOX"), "");
        new ImapSettings("example-imap", "imap.example.org", 993, ImapSettings.Security.TLS, "owner@example.net",
                List.of("INBOX"), "Sent");
        new ImapSettings("example-imap", "imap.example.org", 143, ImapSettings.Security.STARTTLS,
                "owner@example.net", List.of("INBOX"), "Sent");
    }

    @Test
    void theSettingsNeedAFolderAndAPortInRange() {
        assertThrows(IllegalArgumentException.class, () -> new ImapSettings("example-imap",
                "imap.example.org", 993, ImapSettings.Security.TLS, "owner@example.net", List.of(), ""));
        assertThrows(IllegalArgumentException.class, () -> new ImapSettings("example-imap",
                "imap.example.org", 0, ImapSettings.Security.TLS, "owner@example.net", List.of("INBOX"), ""));
        assertThrows(IllegalArgumentException.class, () -> new ImapSettings("",
                "imap.example.org", 993, ImapSettings.Security.TLS, "owner@example.net", List.of("INBOX"), ""));
    }

    @Test
    void theFolderListIsCopiedAndTheSentFolderIsOptional() {
        List<String> folders = new ArrayList<>(List.of("INBOX"));
        ImapSettings settings = new ImapSettings("example-imap", "imap.example.org", 993,
                ImapSettings.Security.TLS, "owner@example.net", folders, "");
        folders.add("Archive");

        assertEquals(List.of("INBOX"), settings.folders());
        assertFalse(settings.looksForReplies());
        assertTrue(new ImapSettings("example-imap", "imap.example.org", 993, ImapSettings.Security.TLS,
                "owner@example.net", List.of("INBOX"), "Sent").looksForReplies());
    }
}
