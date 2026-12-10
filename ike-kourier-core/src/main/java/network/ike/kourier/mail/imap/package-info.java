/**
 * The IMAP mail adapter: reads an IMAP store read-only with Jakarta Mail, launches one mail
 * triage kourier for each new message, records a moved message as a new version of its Mail
 * store location, and reports how often the headers the Mail message pattern relies on are
 * absent or repeated.
 *
 * <p>Nothing here changes the store, and nothing here reads, writes or logs a credential: the
 * password comes from a supplier the caller passes in and is used for one sign-in.
 */
package network.ike.kourier.mail.imap;
