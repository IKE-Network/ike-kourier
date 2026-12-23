/**
 * The curator's view of kourier stations: the kouriers that wait for a person's decision, and the
 * decision recorded as the curator's turn. A plugin of the Kourier Dashboard, and a window of its
 * own.
 */
module network.ike.kourier.curator.view {
    exports network.ike.kourier.curator.view;

    requires transitive network.ike.kourier.plugin;
    requires tools.jackson.databind;
    requires network.ike.desktop;
    // The rich text control: a message is read as selectable text with headings, lists and links.
    requires jfx.incubator.richtext;

    provides network.ike.kourier.plugin.KourierPlugin
            with network.ike.kourier.curator.view.CuratorPlugin;
}
