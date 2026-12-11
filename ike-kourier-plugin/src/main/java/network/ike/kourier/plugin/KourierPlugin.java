package network.ike.kourier.plugin;

import javafx.scene.layout.Region;

/**
 * A view of the kouriers at the fleet's stations, which the Kourier Dashboard shows as a tab and a
 * plugin may also show in a window of its own. The host finds plugins with {@link
 * java.util.ServiceLoader}; a plugin has a public constructor that takes nothing.
 */
public interface KourierPlugin {

    /**
     * The plugin's name, for its tab or its window.
     *
     * @return such as "Curator"
     */
    String title();

    /**
     * Builds the plugin's region. The host calls it on the JavaFX thread, once for each place it shows
     * the plugin, and calls {@link #close} on what it built when that place goes away.
     *
     * @param context what the host gives: the fleet's stations and the user's home
     * @return the region
     */
    Region create(KourierPluginContext context);

    /**
     * Stops what a region built by {@link #create} runs in the background. Does nothing unless the
     * plugin overrides it.
     *
     * @param region a region {@link #create} built
     */
    default void close(Region region) {
    }
}
