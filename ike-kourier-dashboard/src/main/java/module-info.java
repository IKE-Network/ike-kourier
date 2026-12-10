/**
 * The Kourier Dashboard: the window and the headless command that install, start, stop and
 * examine the kourier stations of a fleet.
 */
module network.ike.kourier.dashboard {
    exports network.ike.kourier.dashboard;

    requires javafx.controls;
    requires tools.jackson.databind;
    requires java.net.http;
}
