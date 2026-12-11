package network.ike.kourier.curator.view;

import javafx.scene.layout.Region;
import network.ike.kourier.plugin.KourierPlugin;
import network.ike.kourier.plugin.KourierPluginContext;

import java.time.Duration;
import java.time.ZoneId;

/** The curator's view as a plugin of the Kourier Dashboard: a tab called Curator. */
public final class CuratorPlugin implements KourierPlugin {

    /** Creates the plugin; {@link java.util.ServiceLoader} calls this. */
    public CuratorPlugin() {
    }

    @Override
    public String title() {
        return "Curator";
    }

    @Override
    public Region create(KourierPluginContext context) {
        return new CuratorView(context, new CuratorClient(context.home(), CuratorClient.processes(Duration.ofMinutes(1))),
                ZoneId.systemDefault());
    }

    @Override
    public void close(Region region) {
        if (region instanceof CuratorView view) {
            view.close();
        }
    }
}
