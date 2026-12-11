package network.ike.kourier.dashboard;

import javafx.application.Application;
import javafx.scene.Scene;
import javafx.scene.image.Image;
import javafx.scene.layout.BorderPane;
import javafx.stage.Stage;
import network.ike.kourier.menus.AppCommands;
import network.ike.kourier.menus.StandardMenus;

import java.net.URI;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

/**
 * The Kourier Dashboard: one window that shows the machines of the fleet and, for each, whether
 * the station software is installed and which stations it holds; installs the software; creates, starts,
 * stops and removes a station; keeps which stations the fleet has and gives them the fleet's
 * configuration; lists the kouriers a station holds; and shows the chain of a chosen kourier. It talks
 * to a station only through the station's command, and reads every machine again every few seconds while
 * the window is showing.
 */
public final class KourierDashboardApp extends Application {

    private FleetModel model;
    private KourierDashboardView view;
    private DashboardUpdate selfUpdate;
    private PluginTabs tabs;

    /** Creates the application; JavaFX instantiates it. */
    public KourierDashboardApp() {
    }

    /**
     * Starts the dashboard.
     *
     * @param args the command line, passed to JavaFX
     */
    public static void main(String[] args) {
        launch(args);
    }

    /**
     * Gives the window's icon at each size it is drawn in, smallest first: the K of the IKE wordmark
     * with lines of speed behind it, rendered by {@code src/main/icons/render-icons.sh}. Windows and
     * Linux choose among these for the title bar and the task bar; macOS shows the application's own
     * icon instead.
     *
     * @return the icon at 16, 32, 48, 64, 128 and 256 pixels
     */
    static List<Image> icons() {
        return IntStream.of(16, 32, 48, 64, 128, 256)
                .mapToObj(pixels -> new Image(
                        KourierDashboardApp.class.getResourceAsStream("icon-" + pixels + ".png")))
                .toList();
    }

    /**
     * What the menus' application commands do: About tells what the Kourier Dashboard is, there are
     * no settings, and Quit closes the window, which stops watching the fleet.
     *
     * @param stage the window
     * @return the commands
     */
    private static AppCommands commands(Stage stage) {
        return new AppCommands("Kourier Dashboard",
                () -> StandardMenus.about(stage, "Kourier Dashboard", "Installs, starts, stops and examines the "
                        + "kourier stations of a fleet, and shows its plugins' views of their kouriers."),
                Optional.empty(), StandardMenus::quit, URI.create("https://github.com/IKE-Network/ike-kourier"));
    }

    /**
     * Opens the window over the real fleet.
     *
     * @param stage the window
     */
    @Override
    public void start(Stage stage) {
        model = new FleetModel(new Fleet(), new StationClient(), new FleetMembers(FleetMembers.defaultFile()));
        selfUpdate = DashboardUpdate.ofThisDashboard(javafx.application.Platform::exit);
        view = new KourierDashboardView(model, ZoneId.systemDefault(), KourierDashboardView.inDialog(() -> stage),
                AddStationPane.inDialog(() -> stage), selfUpdate);
        stage.setTitle("Kourier Dashboard");
        stage.getIcons().setAll(icons());
        java.nio.file.Path home = java.nio.file.Path.of(System.getProperty("user.home"));
        tabs = new PluginTabs(view.root(), model, home, PluginTabs.load(home));
        BorderPane window = new BorderPane(tabs.root());
        window.setTop(StandardMenus.menuBar(stage, commands(stage), List.of(), tabs.viewItems()));
        stage.setScene(new Scene(window, 1180, 760));
        stage.setOnShown(event -> {
            model.start();
            selfUpdate.start();
        });
        stage.setOnHidden(event -> {
            tabs.close();
            model.stop();
        });
        stage.show();
    }

    /** Stops reading the machines when the application ends. */
    @Override
    public void stop() {
        if (view != null) {
            view.dispose();
        }
        if (model != null) {
            model.close();
        }
        if (selfUpdate != null) {
            selfUpdate.close();
        }
    }
}
