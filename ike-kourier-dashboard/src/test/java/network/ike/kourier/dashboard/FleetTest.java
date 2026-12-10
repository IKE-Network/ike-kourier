package network.ike.kourier.dashboard;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The fleet is the lines of a peers file, with this machine recognised among them by its local
 * host name, or added when the file does not list it.
 */
class FleetTest {

    @TempDir
    Path work;

    private Path peers(String content) throws IOException {
        return Files.writeString(work.resolve("peers.conf"), content);
    }

    @Test
    void commentsAndBlankLinesAreSkipped() throws IOException {
        Path file = peers("""
                # The machines sharing ike-dev

                kec-studio.local
                  Komet-MacBook.local   # the laptop
                #graphlet.local
                graphlet.local
                kec-studio.local
                """);

        assertEquals(List.of("kec-studio.local", "Komet-MacBook.local", "graphlet.local", "kec-studio.local"),
                Fleet.hosts(file));
        Fleet fleet = new Fleet(file, () -> "elsewhere");
        assertEquals(List.of("kec-studio.local", "Komet-MacBook.local", "graphlet.local", "elsewhere"),
                fleet.machines().stream().map(Machine::host).toList(), "a host listed twice is one machine");
    }

    @Test
    void thisMachineIsRecognisedWhateverTheCaseAndWithoutDotLocal() throws IOException {
        Path file = peers("kec-studio.local\nKomet-MacBook.local\n");

        Fleet fleet = new Fleet(file, () -> "komet-macbook");

        assertEquals(2, fleet.machines().size());
        assertFalse(fleet.machines().get(0).local());
        assertTrue(fleet.machines().get(1).local());
        assertEquals("Komet-MacBook.local", fleet.local().host());
        assertEquals("Komet-MacBook.local (this Mac)", fleet.local().shownName());

        Fleet dotted = new Fleet(file, () -> "KEC-Studio.local\n");
        assertEquals("kec-studio.local", dotted.local().host());
    }

    @Test
    void aMachineThePeersFileDoesNotListIsAdded() throws IOException {
        Fleet fleet = new Fleet(peers("kec-studio.local\n"), () -> "Travel-Mac");

        assertEquals(List.of(new Machine("kec-studio.local", false), new Machine("Travel-Mac", true)),
                fleet.machines());
    }

    @Test
    void withoutAPeersFileTheFleetIsThisMachineAlone() {
        Fleet fleet = new Fleet(work.resolve("no-such-peers.conf"), () -> "Travel-Mac");

        assertEquals(List.of(new Machine("Travel-Mac", true)), fleet.machines());
    }

    @Test
    void aMachineIsFoundByLocalOrByItsHost() throws IOException {
        Fleet fleet = new Fleet(peers("kec-studio.local\nKomet-MacBook.local\n"), () -> "Komet-MacBook");

        assertEquals("Komet-MacBook.local", fleet.find("local").orElseThrow().host());
        assertEquals("kec-studio.local", fleet.find("kec-studio.local").orElseThrow().host());
        assertEquals("kec-studio.local", fleet.find("KEC-Studio").orElseThrow().host());
        assertTrue(fleet.find("nowhere.local").isEmpty());
        assertTrue(fleet.find("").isEmpty());
    }

    @Test
    void theRealLocalNameIsNeverBlank() {
        assertFalse(new LocalHostName().get().isBlank());
    }
}
