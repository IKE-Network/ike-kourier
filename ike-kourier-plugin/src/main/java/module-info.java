/**
 * The plugin interface of the Kourier Dashboard: {@link network.ike.kourier.plugin.KourierPlugin},
 * a view of the kouriers at the fleet's stations, and what the host gives it.
 */
module network.ike.kourier.plugin {
    exports network.ike.kourier.plugin;

    requires transitive javafx.controls;

    uses network.ike.kourier.plugin.KourierPlugin;
}
