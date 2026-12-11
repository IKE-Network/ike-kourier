package network.ike.kourier.curator.view;

import network.ike.kourier.plugin.StationAddress;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** How the view runs a station's command, here and on another machine. */
class CuratorClientTest {

    private static final Path HOME = Path.of("/Users/example");
    private static final StationAddress HERE = new StationAddress("this-mac.local", "desk-1", true);
    private static final StationAddress THERE = new StationAddress("studio.example.org", "studio-1", false);

    @Test
    void onThisMachineTheCommandRunsDirectly() {
        CuratorClient client = new CuratorClient(HOME, (line, input) -> new CuratorClient.Answer(0, "", ""));
        assertEquals(List.of("/Users/example/.ike/kourier/bin/kourier", "--station", "desk-1", "curator-waiting"),
                client.commandLine(HERE, List.of("curator-waiting")));
    }

    @Test
    void onAnotherMachineItRunsOverSshWithTheFleetKeyAndNoAgent() {
        CuratorClient client = new CuratorClient(HOME, (line, input) -> new CuratorClient.Answer(0, "", ""));
        assertEquals(List.of("/usr/bin/ssh", "-i", "/Users/example/.ssh/id_ed25519_fleet", "-o", "BatchMode=yes",
                        "-o", "IdentitiesOnly=yes", "-o", "IdentityAgent=none", "-o", "ConnectTimeout=10", "--",
                        "studio.example.org",
                        "\"$HOME/.ike/kourier/bin/kourier\" '--station' 'studio-1' 'curator-decide' 'k-1' 'dismiss'"),
                client.commandLine(THERE, List.of("curator-decide", "k-1", "dismiss")));
    }

    @Test
    void aWordThatIsNotANameIsRefusedAndAReasonGoesOnStandardInput() throws CuratorException {
        List<String> inputs = new ArrayList<>();
        CuratorClient client = new CuratorClient(HOME, (line, input) -> {
            inputs.add(input);
            return new CuratorClient.Answer(0, "delivered\n", "");
        });
        assertThrows(IllegalArgumentException.class,
                () -> client.commandLine(THERE, List.of("curator-decide", "k-1; rm -rf ~")));
        assertEquals("delivered", client.decide(THERE, "k-1", List.of("ask-again", "r-1"), "Not junk: my chair."));
        assertEquals(List.of("Not junk: my chair."), inputs);
    }

    @Test
    void sshFailingToConnectSaysTheHostCouldNotBeReachedWithWhatSshSaid() {
        CuratorClient client = new CuratorClient(HOME,
                (line, input) -> new CuratorClient.Answer(255, "", "ssh: connect to host studio.example.org: No route\n"));
        CuratorException e = assertThrows(CuratorException.class, () -> client.waiting(THERE));
        assertEquals("studio.example.org could not be reached over ssh.\nssh: connect to host studio.example.org:"
                + " No route", e.getMessage());

        CuratorClient refusing = new CuratorClient(HOME,
                (line, input) -> new CuratorClient.Answer(1, "", "Station desk-1 has no curator service.\n"));
        CuratorException refused = assertThrows(CuratorException.class, () -> refusing.waiting(HERE));
        assertTrue(refused.getMessage().contains("has no curator service"), refused.getMessage());
    }
}
