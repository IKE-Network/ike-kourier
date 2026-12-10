package network.ike.kourier.dashboard;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Objects;

/**
 * How the dashboard reaches the stations: the programs and files it runs and the time it gives them.
 * Everything a test must not touch on the real machine is named here, so a test names stand-ins.
 *
 * @param ssh                 the ssh program that reaches every machine but this one
 * @param fleetKey            the key ssh offers, and the only one: the fleet's own key on disk
 * @param stationCommand         the station's command on this machine
 * @param installScript       the script that builds and installs the station on this machine
 * @param remoteInstallScript where that script is on another machine, under its home folder
 * @param commandTimeout      how long a command of the station may run
 * @param installTimeout      how long an install may run
 */
public record StationAccess(Path ssh, Path fleetKey, Path stationCommand, Path installScript, String remoteInstallScript,
                         Duration commandTimeout, Duration installTimeout) {

    /** The install script under the home folder of every machine, in the synced source. */
    public static final String INSTALL_SCRIPT = "ike-dev/ike-kourier/scripts/install-station.sh";

    /** How long a command of the station may run unless told otherwise. */
    public static final Duration COMMAND_TIMEOUT = Duration.ofSeconds(20);

    /** How long an install may run unless told otherwise: it builds the station from source. */
    public static final Duration INSTALL_TIMEOUT = Duration.ofMinutes(15);

    /**
     * Checks that nothing is missing.
     *
     * @param ssh                 the ssh program
     * @param fleetKey            the key ssh offers
     * @param stationCommand         the station's command on this machine
     * @param installScript       the install script on this machine
     * @param remoteInstallScript the install script on another machine, under its home folder
     * @param commandTimeout      how long a command of the station may run
     * @param installTimeout      how long an install may run
     */
    public StationAccess {
        Objects.requireNonNull(ssh, "ssh");
        Objects.requireNonNull(fleetKey, "fleetKey");
        Objects.requireNonNull(stationCommand, "stationCommand");
        Objects.requireNonNull(installScript, "installScript");
        Objects.requireNonNull(remoteInstallScript, "remoteInstallScript");
        Objects.requireNonNull(commandTimeout, "commandTimeout");
        Objects.requireNonNull(installTimeout, "installTimeout");
    }

    /**
     * The real thing: {@code /usr/bin/ssh}, the fleet key in {@code ~/.ssh}, the station's command in
     * {@code ~/.ike/kourier/bin} and the install script in {@code ~/ike-dev/ike-kourier/scripts}.
     *
     * @return the standard access
     */
    public static StationAccess standard() {
        Path home = Path.of(System.getProperty("user.home"));
        return new StationAccess(Path.of("/usr/bin/ssh"), home.resolve(".ssh").resolve("id_ed25519_fleet"),
                home.resolve(StationHome.COMMAND), home.resolve(INSTALL_SCRIPT), INSTALL_SCRIPT,
                COMMAND_TIMEOUT, INSTALL_TIMEOUT);
    }
}
