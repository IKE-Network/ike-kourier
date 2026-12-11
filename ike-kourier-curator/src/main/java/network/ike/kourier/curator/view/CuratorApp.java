package network.ike.kourier.curator.view;

import javafx.application.Application;
import javafx.scene.Scene;
import javafx.scene.control.MenuItem;
import javafx.scene.image.Image;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.Region;
import javafx.stage.Stage;
import network.ike.kourier.menus.AppCommands;
import network.ike.kourier.menus.StandardMenus;
import network.ike.kourier.plugin.KourierPluginContext;
import network.ike.kourier.plugin.StationAddress;

import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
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
        window.setTop(StandardMenus.menuBar(stage, commands(stage), List.of(), viewItems()));
        stage.setScene(new Scene(window, 1100, 720));
        stage.show();
    }

    /**
     * What the menus' application commands do: About tells what Kourier Curator is, there are no
     * settings, and Quit closes the window.
     *
     * @param stage the window
     * @return the commands
     */
    private static AppCommands commands(Stage stage) {
        return new AppCommands(NAME,
                () -> StandardMenus.about(stage, NAME, "Shows the kouriers waiting for a person's decision at "
                        + "the fleet's curator stations, and records the decision as the curator's turn."),
                Optional.empty(), StandardMenus::quit, GETTING_STARTED);
    }

    /** View: Refresh, which reads the fleet's stations and the chosen station again. */
    private List<MenuItem> viewItems() {
        MenuItem refresh = new MenuItem("Refresh");
        refresh.setAccelerator(new KeyCodeCombination(KeyCode.R, KeyCombination.SHORTCUT_DOWN));
        refresh.setOnAction(event -> {
            if (region instanceof CuratorView view) {
                view.refresh();
            }
        });
        return List.of(refresh);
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
