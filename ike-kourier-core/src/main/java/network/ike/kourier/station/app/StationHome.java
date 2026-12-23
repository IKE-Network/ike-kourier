package network.ike.kourier.station.app;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

/**
 * The home folder of one kourier station and where each thing in it is kept. A machine may hold
 * several stations, each in its own folder under a {@link KourierRoot}.
 *
 * <p>A home is never under the synced
 * {@code ~/ike-dev}: it holds the services' private keys and the station's kouriers, and a kourier
 * reaches another machine only through a transport.
 *
 * @param folder the home folder
 */
public record StationHome(Path folder) {

    /**
     * Checks the folder.
     *
     * @throws IllegalArgumentException if the folder is in or under a folder named
     *                                  {@code ike-dev}
     */
    public StationHome {
        folder = Objects.requireNonNull(folder, "folder").toAbsolutePath().normalize();
        for (Path segment : folder) {
            if (segment.toString().equals("ike-dev")) {
                throw new IllegalArgumentException(
                        "A kourier station's home is never in the synced ike-dev folder: " + folder);
            }
        }
    }

    /**
     * The station's name: the name of its folder.
     *
     * @return the name
     */
    public String name() {
        return folder.getFileName().toString();
    }

    /**
     * The fleet configuration the station was last given: the cards of every station of the fleet.
     *
     * @return {@code fleet.json} in the home
     */
    public Path fleet() {
        return folder.resolve("fleet.json");
    }

    /**
     * The station's settings file.
     *
     * @return {@code station.properties} in the home
     */
    public Path settings() {
        return folder.resolve("station.properties");
    }

    /**
     * The file that says which mailbox the station reads, when it reads one. It holds no password.
     *
     * @return {@code mail.properties} in the home
     */
    public Path mail() {
        return folder.resolve("mail.properties");
    }

    /**
     * The file the running station writes after each scan of its mailbox: how far the mailbox has
     * been read and what the last scan did.
     *
     * @return {@code mail-state.properties} in the home
     */
    public Path mailState() {
        return folder.resolve("mail-state.properties");
    }

    /**
     * The key vault: the services' private keys, readable by the owner alone.
     *
     * @return {@code keys} in the home
     */
    public Path keys() {
        return folder.resolve("keys");
    }

    /**
     * The registry file the station trusts.
     *
     * @return {@code services.registry.pb} in the home
     */
    public Path registry() {
        return folder.resolve("services.registry.pb");
    }

    /**
     * The file station's folder: its delivery folder, its accepted kouriers and its dead letters.
     *
     * @return {@code station} in the home
     */
    public Path station() {
        return folder.resolve("station");
    }

    /**
     * The file the running station writes after every pass.
     *
     * @return {@code status.json} in the home
     */
    public Path status() {
        return folder.resolve("status.json");
    }

    /**
     * The file the launchd agent sends the station's output to.
     *
     * @return {@code log/station.log} in the home
     */
    public Path log() {
        return folder.resolve("log").resolve("station.log");
    }

    /**
     * The folder of the pictures the station fetched for the kouriers that wait for its curator.
     *
     * @return {@code pictures} in the home
     */
    public Path pictures() {
        return folder.resolve("pictures");
    }

    /**
     * The list of senders the owner named as safe, an entry to a line.
     *
     * @return {@code safe-senders.txt} in the home
     */
    public Path safeSenders() {
        return folder.resolve("safe-senders.txt");
    }

    /**
     * The list of senders taken from the owner's address book, an entry to a line. It is replaced
     * whole each time the address book is read.
     *
     * @return {@code safe-senders-contacts.txt} in the home
     */
    public Path contactSenders() {
        return folder.resolve("safe-senders-contacts.txt");
    }

    /**
     * The file with the name the owner's mail service writes its findings about a sender under.
     *
     * @return {@code mail-signer.txt} in the home
     */
    public Path mailSigner() {
        return folder.resolve("mail-signer.txt");
    }

    /**
     * The folder a transport keeps a file in while it copies it to another machine.
     *
     * @return {@code spool} in the home
     */
    public Path spool() {
        return folder.resolve("spool");
    }

    /**
     * Whether the station has been set up: its settings and its registry file exist.
     *
     * @return true after a set-up
     */
    public boolean initialised() {
        return Files.isRegularFile(settings()) && Files.isRegularFile(registry());
    }

    /**
     * The name of this machine in the fleet: the content of {@code ~/.ike-machine-id}, which the
     * lease system captures once, or the host name where that file is missing.
     *
     * @return the machine's name, never empty
     */
    public static String machine() {
        Path identity = Path.of(System.getProperty("user.home"), ".ike-machine-id");
        try {
            if (Files.isRegularFile(identity)) {
                String name = Files.readString(identity, StandardCharsets.UTF_8).strip();
                if (!name.isEmpty()) {
                    return name;
                }
            }
        } catch (IOException e) {
            // The host name serves.
        }
        try {
            return java.net.InetAddress.getLocalHost().getHostName();
        } catch (IOException e) {
            return "this-machine";
        }
    }
}
