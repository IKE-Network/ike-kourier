/**
 * The station runner: the piece that makes one node work unattended. It takes in deliveries,
 * shows each kourier to the node's stations in three phases, accepts their commits into the
 * node, and delivers the kouriers that gained a commit to the stations on other nodes, with the
 * failsafe of rules D2 and D7.
 */
package network.ike.kourier.runner;
