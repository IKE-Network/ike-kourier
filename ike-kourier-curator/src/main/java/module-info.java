/**
 * The curator's view of kourier stations: the kouriers that wait for a person's decision, and the
 * decision recorded as the curator's turn. A host shows it through {@link
 * network.ike.kourier.curator.view.CuratorPanel}, found with {@link java.util.ServiceLoader}.
 */
module network.ike.kourier.curator.view {
    exports network.ike.kourier.curator.view;

    requires transitive javafx.controls;
    requires tools.jackson.databind;

    uses network.ike.kourier.curator.view.CuratorPanel;
    provides network.ike.kourier.curator.view.CuratorPanel
            with network.ike.kourier.curator.view.FleetCuratorPanel;
}
