package network.ike.kourier.node.app;

import network.ike.kourier.KourierException;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

/**
 * What a node's settings file says: the machine's name, how often the node makes a pass, how
 * long a kourier is left quiet before a round is closed, the hop budget of a kourier launched
 * here, and the station concept of each role the node plays.
 *
 * <p>The file holds no credential. It is a Java properties file:
 * {@code machine}, {@code node}, {@code interval.seconds}, {@code quiet.seconds}, {@code hop.budget}, and one
 * {@code station.<role>} line for each role, whose value is the station concept's UUID.
 *
 * @param machine     the machine's name in the fleet
 * @param node        the node's name on its machine
 * @param interval    the time between two passes
 * @param quietPeriod how long a kourier is unchanged before the kernel is shown it
 * @param hopBudget   the hop budget of a kourier launched on this node
 * @param stations    the station concept of each role, in the order of {@link Role}
 */
public record NodeSettings(String machine, String node, Duration interval, Duration quietPeriod, long hopBudget,
                           Map<Role, UUID> stations) {

    /** A role a node's station plays in mail triage. */
    public enum Role {
        /** Launches a kourier for a message. */
        MAIL_ADAPTER("mail-adapter", "Mail adapter"),
        /** Recommends a disposition from what earlier kouriers settled on. */
        SCORING("scoring", "Scoring"),
        /** Closes each round and settles the thread. */
        KERNEL("kernel", "Kernel"),
        /** The person who ratifies, challenges or retracts. */
        CURATOR("curator", "Curator");

        private final String key;
        private final String label;

        Role(String key, String label) {
            this.key = key;
            this.label = label;
        }

        /**
         * The role a word names.
         *
         * @param word the role's word, such as {@code kernel}
         * @return the role
         * @throws IllegalArgumentException if no role has the word
         */
        public static Role of(String word) {
            for (Role role : values()) {
                if (role.key.equals(word)) {
                    return role;
                }
            }
            throw new IllegalArgumentException(
                    "No station role is called " + word + ". There are: mail-adapter, scoring, kernel, curator.");
        }

        /**
         * The role's word in the settings file.
         *
         * @return the word after {@code station.}
         */
        public String key() {
            return key;
        }

        /**
         * The role's name for a person.
         *
         * @return a short name
         */
        public String label() {
            return label;
        }
    }

    /**
     * Copies the map.
     */
    public NodeSettings {
        stations = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(stations));
    }

    /**
     * Reads a settings file.
     *
     * @param file the file
     * @return the settings
     * @throws KourierException if the file cannot be read or a value is not what its line needs
     */
    public static NodeSettings read(Path file) {
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            properties.load(reader);
        } catch (IOException e) {
            throw new KourierException("The node's settings file cannot be read: " + file, e);
        }
        try {
            Map<Role, UUID> stations = new LinkedHashMap<>();
            for (Role role : Role.values()) {
                String value = properties.getProperty("station." + role.key());
                if (value != null && !value.isBlank()) {
                    stations.put(role, UUID.fromString(value.strip()));
                }
            }
            return new NodeSettings(properties.getProperty("machine", NodeHome.machine()).strip(),
                    properties.getProperty("node", file.toAbsolutePath().getParent().getFileName().toString()).strip(),
                    Duration.ofSeconds(Long.parseLong(properties.getProperty("interval.seconds", "5").strip())),
                    Duration.ofSeconds(Long.parseLong(properties.getProperty("quiet.seconds", "10").strip())),
                    Long.parseLong(properties.getProperty("hop.budget", "16").strip()), stations);
        } catch (IllegalArgumentException e) {
            throw new KourierException("The node's settings file has a value that cannot be read: " + file, e);
        }
    }

    /**
     * Writes the settings to a file, replacing it.
     *
     * @param file the file
     * @throws KourierException if the file cannot be written
     */
    public void write(Path file) {
        StringBuilder text = new StringBuilder();
        text.append("# The kourier node of this machine. This file holds no credential.\n");
        text.append("machine=").append(machine).append('\n');
        text.append("node=").append(node).append('\n');
        text.append("interval.seconds=").append(interval.toSeconds()).append('\n');
        text.append("quiet.seconds=").append(quietPeriod.toSeconds()).append('\n');
        text.append("hop.budget=").append(hopBudget).append('\n');
        for (Map.Entry<Role, UUID> station : stations.entrySet()) {
            text.append("station.").append(station.getKey().key()).append('=').append(station.getValue()).append('\n');
        }
        try (Writer writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            writer.write(text.toString());
        } catch (IOException e) {
            throw new KourierException("The node's settings file cannot be written: " + file, e);
        }
    }
}
