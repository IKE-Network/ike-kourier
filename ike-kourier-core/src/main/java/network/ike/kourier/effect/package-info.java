/**
 * The effectors: an IMAP effector that carries out a settled mail disposition by moving a
 * message, setting a flag or saving an empty reply draft, the table that says which
 * disposition causes which of those, and the service that writes one Effect record for each
 * action. Nothing here sends mail or deletes a message.
 */
package network.ike.kourier.effect;
