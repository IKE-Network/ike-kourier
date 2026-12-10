/**
 * Delivery of kourier files: a transport to a local folder, a transport over scp, and the
 * failsafe that sends a service's last signed head again when nothing answers. Rules D1, D2, D5
 * and D7 of the contract.
 */
package network.ike.kourier.transport;
