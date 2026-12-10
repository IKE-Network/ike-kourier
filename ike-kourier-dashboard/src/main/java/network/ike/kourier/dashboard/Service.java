package network.ike.kourier.dashboard;

/**
 * One service a station runs, as the station's status names it.
 *
 * @param service the service's UUID, empty when the station did not say
 * @param name    the service's name, empty when the station did not say
 * @param kind    what kind of service it is, empty when the station did not say
 */
public record Service(String service, String name, String kind) {
}
