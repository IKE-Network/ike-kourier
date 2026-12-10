/**
 * The kernel: the station that closes a round. It checks each station bundle for legality, asks
 * the turn policy what happens next, writes the Round close that joins the round's bundles, and
 * settles the kourier when the policy says so.
 */
package network.ike.kourier.kernel;
