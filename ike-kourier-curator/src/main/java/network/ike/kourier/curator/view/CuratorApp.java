package network.ike.kourier.curator.view;

import javafx.application.Application;
import javafx.scene.Scene;
import javafx.scene.layout.Region;
import javafx.stage.Stage;

import java.util.ServiceLoader;

/** The curator's view in a window of its own: the first curator panel there is. */
public final class CuratorApp extends Application {

    private CuratorPanel panel;
    private Region region;

    /** Creates the application; JavaFX calls this. */
    public CuratorApp() {
    }

    @Override
    public void start(Stage stage) {
        panel = ServiceLoader.load(CuratorPanel.class).findFirst().orElseGet(FleetCuratorPanel::new);
        region = panel.create();
        stage.setTitle(panel.title());
        stage.setScene(new Scene(region, 1100, 720));
        stage.show();
    }

    @Override
    public void stop() {
        if (panel != null && region != null) {
            panel.close(region);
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
