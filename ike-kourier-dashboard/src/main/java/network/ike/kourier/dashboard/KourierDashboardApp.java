package network.ike.kourier.dashboard;

import javafx.application.Application;
import javafx.scene.Scene;
import javafx.stage.Stage;

import java.time.ZoneId;

/**
 * The Kourier Dashboard: one window that shows the machines of the fleet and, for each, whether a
 * kourier node is installed and running; installs, starts and stops a node; lists the kouriers a
 * node holds; and shows the chain of a chosen kourier. It talks to a node only through the node's
 * command, and reads every machine again every few seconds while the window is showing.
 */
public final class KourierDashboardApp extends Application {

    private FleetModel model;
    private KourierDashboardView view;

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
        model = new FleetModel(new Fleet(), new NodeClient());
        view = new KourierDashboardView(model, ZoneId.systemDefault(), KourierDashboardView.inDialog(() -> stage));
        stage.setTitle("Kourier Dashboard");
        stage.setScene(new Scene(view.root(), 1180, 760));
        stage.setOnShown(event -> model.start());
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
    }
}
