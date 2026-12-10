package network.ike.kourier.dashboard;

/**
 * One station a node runs, as the node's status names it.
 *
 * @param station the station's UUID, empty when the node did not say
 * @param name    the station's name, empty when the node did not say
 * @param kind    what kind of station it is, empty when the node did not say
 */
public record Station(String station, String name, String kind) {
}
