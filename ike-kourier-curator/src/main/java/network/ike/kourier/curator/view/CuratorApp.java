package network.ike.kourier.curator.view;

import javafx.application.Application;
import javafx.scene.Scene;
import javafx.scene.image.Image;
import javafx.scene.layout.Region;
import javafx.stage.Stage;
import network.ike.kourier.plugin.KourierPluginContext;
import network.ike.kourier.plugin.StationAddress;

import java.nio.file.Path;
import java.util.List;
import java.util.stream.IntStream;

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
        stage.getIcons().setAll(icons());
        stage.setScene(new Scene(region, 1100, 720));
        stage.show();
    }

    /**
     * Gives the window's icon at each size it is drawn in, smallest first: the upright K of the IKE
     * wordmark with the seal of a decision, rendered by {@code src/main/icons/render-icons.sh}. Windows
     * and Linux choose among these for the title bar and the task bar; macOS shows the application's
     * own icon instead.
     *
     * @return the icon at 16, 32, 48, 64, 128 and 256 pixels
     */
    static List<Image> icons() {
        return IntStream.of(16, 32, 48, 64, 128, 256)
                .mapToObj(pixels -> new Image(CuratorApp.class.getResourceAsStream("icon-" + pixels + ".png")))
                .toList();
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
