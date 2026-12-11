/**
 * The Kourier Dashboard: the window and the headless command that install, start, stop and
 * examine the kourier stations of a fleet. The window shows each plugin that views the kouriers
 * at the stations as a tab: those of its own image, the curator's view among them, and those of
 * its plugins folder.
 */
module network.ike.kourier.dashboard {
    exports network.ike.kourier.dashboard;

    requires javafx.controls;
    requires tools.jackson.databind;
    requires java.net.http;
    requires network.ike.kourier.plugin;
    requires network.ike.kourier.menus;
    // Brings the curator's view into the image and the boot layer, so the dashboard's own
    // plugin is found; the dashboard uses nothing of it directly.
    requires network.ike.kourier.curator.view;

    uses network.ike.kourier.plugin.KourierPlugin;
}
