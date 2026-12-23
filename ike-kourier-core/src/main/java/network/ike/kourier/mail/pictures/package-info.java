/**
 * The pictures of a message that are on a server: fetching them safely, keeping what was fetched,
 * and the list of senders for whom a station fetches them without being asked.
 *
 * <p>Asking a server for a picture tells it that the message arrived, when, and from which network
 * address. A station therefore asks once, when the message arrives and not when a person reads it,
 * so the request says nothing about the reading; it asks only over an encrypted connection and
 * never an address inside a private network; and it never asks for a picture that is there to
 * report the reading.
 */
package network.ike.kourier.mail.pictures;
