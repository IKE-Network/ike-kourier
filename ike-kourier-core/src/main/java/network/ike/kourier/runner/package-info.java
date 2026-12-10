/**
 * The service runner: the piece that makes one station work unattended. It takes in deliveries,
 * shows each kourier to the station's services in three phases, accepts their commits into the
 * station, and delivers the kouriers that gained a commit to the services on other stations, with the
 * failsafe of rules D2 and D7.
 */
package network.ike.kourier.runner;
