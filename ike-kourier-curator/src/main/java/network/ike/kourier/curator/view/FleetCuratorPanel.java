package network.ike.kourier.curator.view;

import javafx.scene.layout.Region;

import java.nio.file.Path;
import java.time.ZoneId;

/**
 * The curator's view of the fleet the Kourier Dashboard keeps on this machine: its stations, this
 * machine's first, read with the station software's own command and the fleet key.
 */
public final class FleetCuratorPanel implements CuratorPanel {

    /** Creates the panel; {@link java.util.ServiceLoader} calls this. */
    public FleetCuratorPanel() {
    }

    @Override
    public String title() {
        return "Curator";
    }

    @Override
    public Region create() {
        Path home = Path.of(System.getProperty("user.home"));
        Path kourier = home.resolve(".ike").resolve("kourier");
        return new CuratorView(CuratorStation.ofFleet(kourier.resolve("fleet-members.json"), kourier.resolve("stations")),
                CuratorClient.standard(), ZoneId.systemDefault());
    }
}
