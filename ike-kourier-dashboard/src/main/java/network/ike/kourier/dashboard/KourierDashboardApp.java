package network.ike.kourier.dashboard;

import javafx.application.Application;
import javafx.scene.Scene;
import javafx.stage.Stage;

import java.time.ZoneId;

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
        stage.setScene(new Scene(view.root(), 1180, 760));
        stage.setOnShown(event -> {
            model.start();
            selfUpdate.start();
        });
        stage.setOnHidden(event -> model.stop());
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
