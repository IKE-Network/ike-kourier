/**
 * The language station: a {@link network.ike.kourier.api.Station} that holds a content grant,
 * reads the text of a mail triage kourier's message, asks a model for one mail disposition and
 * a reason, and asserts that disposition with the reason encrypted in Grounds text. The message
 * is untrusted input: its text is evidence for the recommendation and nothing else.
 */
package network.ike.kourier.station.language;
