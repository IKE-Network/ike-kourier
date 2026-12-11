package network.ike.kourier.curator.view;

import javafx.application.Application;
import javafx.scene.Scene;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuItem;
import javafx.scene.image.Image;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.Region;
import javafx.stage.Stage;
import network.ike.desktop.BuildInfo;
import network.ike.desktop.DesktopApp;
import network.ike.desktop.StandardGlyph;
import network.ike.desktop.StandardMenus;
import network.ike.kourier.plugin.KourierPluginContext;
import network.ike.kourier.plugin.StationAddress;

import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.IntStream;

/**
 * The curator's view in a window of its own, over the fleet the Kourier Dashboard keeps on this
 * machine.
 */
public final class CuratorApp extends Application {

    /** The application's name, its window's title. */
    static final String NAME = "Kourier Curator";

    /** What Help's Getting started opens: the kourier project. */
    static final URI GETTING_STARTED = URI.create("https://github.com/IKE-Network/ike-kourier");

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
        stage.setTitle(NAME);
        stage.getIcons().setAll(icons());
        BorderPane window = new BorderPane(region);
        window.setTop(StandardMenus.menuBar(stage, app()).menus(List.of(viewMenu())).build());
        stage.setScene(new Scene(window, 1100, 720));
        stage.show();
    }

    /**
     * Kourier Curator as its menus and About box know it: no settings, and a Quit that closes the window.
     *
     * @return the application
     */
    static DesktopApp app() {
        return DesktopApp.of(NAME, BuildInfo.ofApplication(), GETTING_STARTED).withIcons(icons());
    }

    /** View: Refresh, which reads the fleet's stations and the chosen station again. */
    private Menu viewMenu() {
        MenuItem refresh = StandardGlyph.REFRESH.on(new MenuItem("Refresh"));
        refresh.setAccelerator(new KeyCodeCombination(KeyCode.R, KeyCombination.SHORTCUT_DOWN));
        refresh.setOnAction(event -> {
            if (region instanceof CuratorView view) {
                view.refresh();
            }
        });
        return new Menu("View", null, refresh);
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
