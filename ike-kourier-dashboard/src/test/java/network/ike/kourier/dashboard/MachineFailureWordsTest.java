package network.ike.kourier.dashboard;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The reason a machine could not be read, as the dashboard's detail panel shows it. */
class MachineFailureWordsTest {

    private static final Machine STUDIO = new Machine("studio.example.org", false);

    @Test
    void whatSshSaidFollowsAsItsOwnParagraph() {
        MachineReading reading = new MachineReading(STUDIO, MachineState.UNREACHABLE, List.of(),
                "studio.example.org could not be reached over ssh.\nssh: connect to host studio.example.org"
                        + " port 22: No route to host\n");

        assertEquals("\n\nstudio.example.org could not be reached over ssh.\nssh: connect to host"
                + " studio.example.org port 22: No route to host", KourierDashboardView.said(reading));
    }

    @Test
    void aReadingThatSaidNothingAddsNothing() {
        assertEquals("", KourierDashboardView.said(new MachineReading(STUDIO, MachineState.UNREACHABLE, List.of(), null)));
        assertEquals("", KourierDashboardView.said(new MachineReading(STUDIO, MachineState.FAILED, List.of(), "  ")));
    }
}
