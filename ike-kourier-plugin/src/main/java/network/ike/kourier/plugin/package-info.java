/**
 * The plugin interface of the Kourier Dashboard.
 *
 * <p>A plugin is a module that {@code provides} {@link network.ike.kourier.plugin.KourierPlugin}.
 * The dashboard finds the plugins in its own image and in its plugins folder with {@link
 * network.ike.kourier.plugin.KourierPlugins}, and shows each as a tab. A plugin's region reaches
 * the stations the {@link network.ike.kourier.plugin.KourierPluginContext} names through each
 * station's own command, so a plugin needs nothing else of the kourier software.
 */
package network.ike.kourier.plugin;
