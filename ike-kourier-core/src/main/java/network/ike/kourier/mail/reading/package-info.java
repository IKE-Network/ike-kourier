/**
 * A mail message as a person reads it: its headers decoded, and its body as plain blocks
 * (headings, paragraphs, list items, quotes, rules) with links and the places of pictures.
 *
 * <p>The reading is made where the message's content is opened, at the station. A view draws the
 * blocks and never sees the message's HTML, so nothing the sender wrote is ever run or loaded: no
 * script, no style sheet, no picture and no address is fetched to show a message. A picture is
 * given by its description and a link by where it goes.
 */
package network.ike.kourier.mail.reading;
