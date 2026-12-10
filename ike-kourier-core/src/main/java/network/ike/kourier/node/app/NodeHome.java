package network.ike.kourier.node.app;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

/**
 * The home folder of one kourier node and where each thing in it is kept. A machine may hold
 * several nodes, each in its own folder under a {@link KourierRoot}.
 *
 * <p>A home is never under the synced
 * {@code ~/ike-dev}: it holds the stations' private keys and the node's kouriers, and a kourier
 * reaches another machine only through a transport.
 *
 * @param folder the home folder
 */
public record NodeHome(Path folder) {

    /**
     * Checks the folder.
     *
     * @throws IllegalArgumentException if the folder is in or under a folder named
     *                                  {@code ike-dev}
     */
    public NodeHome {
        folder = Objects.requireNonNull(folder, "folder").toAbsolutePath().normalize();
        for (Path segment : folder) {
            if (segment.toString().equals("ike-dev")) {
                throw new IllegalArgumentException(
                        "A kourier node's home is never in the synced ike-dev folder: " + folder);
            }
        }
    }

    /**
     * The node's name: the name of its folder.
     *
     * @return the name
     */
    public String name() {
        return folder.getFileName().toString();
    }

    /**
     * The fleet configuration the node was last given: the cards of every node of the fleet.
     *
     * @return {@code fleet.json} in the home
     */
    public Path fleet() {
        return folder.resolve("fleet.json");
    }

    /**
     * The node's settings file.
     *
     * @return {@code node.properties} in the home
     */
    public Path settings() {
        return folder.resolve("node.properties");
    }

    /**
     * The key vault: the stations' private keys, readable by the owner alone.
     *
     * @return {@code keys} in the home
     */
    public Path keys() {
        return folder.resolve("keys");
    }

    /**
     * The registry file the node trusts.
     *
     * @return {@code stations.registry.pb} in the home
     */
    public Path registry() {
        return folder.resolve("stations.registry.pb");
    }

    /**
     * The file node's folder: its delivery folder, its accepted kouriers and its dead letters.
     *
     * @return {@code node} in the home
     */
    public Path node() {
        return folder.resolve("node");
    }

    /**
     * The file the running node writes after every pass.
     *
     * @return {@code status.json} in the home
     */
    public Path status() {
        return folder.resolve("status.json");
    }

    /**
     * The file the launchd agent sends the node's output to.
     *
     * @return {@code log/node.log} in the home
     */
    public Path log() {
        return folder.resolve("log").resolve("node.log");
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
     * Whether the node has been set up: its settings and its registry file exist.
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
