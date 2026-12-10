package network.ike.kourier.node.app;

import network.ike.kourier.KourierException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The folder that holds a machine's kourier software and its nodes: {@code ~/.ike/kourier}
 * unless the environment variable {@code IKE_KOURIER_HOME} names another folder. The software is
 * in {@code app} and {@code bin}; each node has a folder of its own under {@code nodes}.
 *
 * @param folder the folder
 */
public record KourierRoot(Path folder) {

    /** The environment variable that names a root other than {@code ~/.ike/kourier}. */
    public static final String VARIABLE = "IKE_KOURIER_HOME";

    /** What a node's name is made of: lower-case letters, digits and hyphens, at most 32. */
    public static final Pattern NODE_NAME = Pattern.compile("[a-z0-9][a-z0-9-]{0,31}");

    /**
     * Makes the folder absolute.
     */
    public KourierRoot {
        folder = Objects.requireNonNull(folder, "folder").toAbsolutePath().normalize();
    }

    /**
     * The root this process should use.
     *
     * @return the folder {@code IKE_KOURIER_HOME} names, or {@code ~/.ike/kourier}
     */
    public static KourierRoot resolve() {
        String named = System.getenv(VARIABLE);
        if (named != null && !named.isBlank()) {
            return new KourierRoot(Path.of(named));
        }
        return new KourierRoot(Path.of(System.getProperty("user.home"), ".ike", "kourier"));
    }

    /**
     * The command that runs the node software.
     *
     * @return {@code bin/kourier} in the root
     */
    public Path command() {
        return folder.resolve("bin").resolve("kourier");
    }

    /**
     * The home of a node.
     *
     * @param name the node's name
     * @return the node's home, which may not exist yet
     * @throws IllegalArgumentException if the name is not a node name
     */
    public NodeHome node(String name) {
        if (name == null || !NODE_NAME.matcher(name).matches()) {
            throw new IllegalArgumentException(
                    "A node's name is lower-case letters, digits and hyphens, at most 32: " + name);
        }
        return new NodeHome(folder.resolve("nodes").resolve(name));
    }

    /**
     * The nodes that have been created on this machine.
     *
     * @return the homes of the nodes that have a settings file, in name order
     */
    public List<NodeHome> nodes() {
        Path nodes = folder.resolve("nodes");
        List<NodeHome> homes = new ArrayList<>();
        if (!Files.isDirectory(nodes)) {
            return homes;
        }
        try (Stream<Path> folders = Files.list(nodes)) {
            for (Path one : folders.sorted().toList()) {
                if (NODE_NAME.matcher(one.getFileName().toString()).matches()
                        && Files.isRegularFile(one.resolve("node.properties"))) {
                    homes.add(new NodeHome(one));
                }
            }
        } catch (IOException e) {
            throw new KourierException("The nodes of " + folder + " cannot be listed.", e);
        }
        return homes;
    }
}
