/**
 * The scoring service: a {@link network.ike.kourier.api.Service} that scores the open
 * recommendations on a mail triage kourier and asserts the likeliest mail disposition, from the
 * clear header fields of the message and a declared cache of settled kouriers. It holds no
 * content grant and reads no encrypted field.
 */
package network.ike.kourier.service.scoring;
