/**
 * The curator's side of a kourier: what a person sees of a kourier that waits for the curator, and
 * the curator's turn that records the person's decision.
 *
 * <p>A decision is a move the dialog already has, written by the curator service and signed with
 * its key on the station that holds it: accepting a recommendation is a Concede move, choosing
 * another disposition is the curator's own Assert move, dismissing the recommendations is a
 * Retract move on each, and asking again is a Challenge move.
 */
package network.ike.kourier.curator;
