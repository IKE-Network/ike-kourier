package network.ike.kourier.curator.view;

import javafx.scene.layout.Region;

/**
 * A panel a host shows: the plugin interface of the curator's view. A host finds the panels with
 * {@link java.util.ServiceLoader}, shows each one's title where it names panels, and asks for the
 * region when the panel is first shown. The panel needs nothing from the host: it finds its
 * stations itself.
 */
public interface CuratorPanel {

    /**
     * The panel's name, for a tab, a menu item or a window's title.
     *
     * @return such as "Curator"
     */
    String title();

    /**
     * Builds the panel's region. A host calls it on the JavaFX thread, once for each place it shows
     * the panel, and calls {@link #close} on what it built when that place goes away.
     *
     * @return the region
     */
    Region create();

    /**
     * Stops what a region built by {@link #create} runs in the background.
     *
     * @param region a region {@link #create} built
     */
    default void close(Region region) {
        if (region instanceof CuratorView view) {
            view.close();
        }
    }
}
