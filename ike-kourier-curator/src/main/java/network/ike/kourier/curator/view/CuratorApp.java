package network.ike.kourier.curator.view;

import javafx.application.Application;
import javafx.scene.Scene;
import javafx.scene.layout.Region;
import javafx.stage.Stage;
import network.ike.kourier.plugin.KourierPluginContext;
import network.ike.kourier.plugin.StationAddress;

import java.nio.file.Path;
import java.util.List;

/**
 * The curator's view in a window of its own, over the fleet the Kourier Dashboard keeps on this
 * machine.
 */
public final class CuratorApp extends Application {

    private final CuratorPlugin plugin = new CuratorPlugin();
    private Region region;

    /** Creates the application; JavaFX calls this. */
    public CuratorApp() {
    }

    @Override
    public void start(Stage stage) {
        Path home = Path.of(System.getProperty("user.home"));
        Path kourier = home.resolve(".ike").resolve("kourier");
        KourierPluginContext context = new KourierPluginContext() {
            @Override
            public List<StationAddress> stations() {
                return FleetFile.stations(kourier.resolve("fleet-members.json"), kourier.resolve("stations"));
            }

            @Override
            public Path home() {
                return home;
            }
        };
        region = plugin.create(context);
        stage.setTitle("Kourier " + plugin.title());
        stage.setScene(new Scene(region, 1100, 720));
        stage.show();
    }

    @Override
    public void stop() {
        if (region != null) {
            plugin.close(region);
        }
    }

    /**
     * Starts the window.
     *
     * @param args not used
     */
    public static void main(String[] args) {
        launch(args);
    }
}
