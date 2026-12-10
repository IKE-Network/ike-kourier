package network.ike.kourier;

import network.ike.kourier.golden.GoldenKouriers;
import network.ike.kourier.golden.ProposalTables;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that the committed golden files and proposal tables are what the code writes today. A
 * failure means the contract changed: regenerate the files with {@code GoldenKouriers.main} and
 * review the difference.
 */
class GoldenFilesTest {

    @Test
    void theCommittedGoldenFilesAreCurrent() throws IOException {
        Path folder = Path.of("golden");
        for (Map.Entry<String, byte[]> file : GoldenKouriers.files().entrySet()) {
            Path path = folder.resolve(file.getKey());
            assertTrue(Files.exists(path), path + " is missing");
            assertArrayEquals(file.getValue(), Files.readAllBytes(path), path + " is out of date");
        }
    }

    @Test
    void theCommittedProposalTablesAreCurrent() throws IOException {
        assertEquals(ProposalTables.asciidoc(), Files.readString(Path.of("..", "contract", "proposed-patterns.adoc")));
    }
}
