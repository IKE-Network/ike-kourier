package network.ike.kourier.station.language;

/**
 * What a model answered about one message.
 *
 * @param disposition the name of the disposition it chose, one of the names it was allowed
 * @param reason      why, in words a person can read
 */
public record DispositionAnswer(String disposition, String reason) {
}
