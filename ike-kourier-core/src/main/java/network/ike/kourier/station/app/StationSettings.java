package network.ike.kourier.station.app;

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
 * What a station's settings file says: the machine's name, how often the station makes a pass, how
 * long a kourier is left quiet before a round is closed, the hop budget of a kourier launched
 * here, and the service concept of each role the station plays.
 *
 * <p>The file holds no credential. It is a Java properties file:
 * {@code machine}, {@code station}, {@code interval.seconds}, {@code quiet.seconds}, {@code hop.budget}, and one
 * {@code service.<role>} line for each role, whose value is the service concept's UUID.
 *
 * @param machine     the machine's name in the fleet
 * @param station        the station's name on its machine
 * @param interval    the time between two passes
 * @param quietPeriod how long a kourier is unchanged before the kernel is shown it
 * @param hopBudget   the hop budget of a kourier launched on this station
 * @param services    the service concept of each role, in the order of {@link ServiceKind}
 */
public record StationSettings(String machine, String station, Duration interval, Duration quietPeriod, long hopBudget,
                           Map<ServiceKind, UUID> services) {

    /** A role a station's service plays in mail triage. */
    public enum ServiceKind {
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

        ServiceKind(String key, String label) {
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
        public static ServiceKind of(String word) {
            for (ServiceKind role : values()) {
                if (role.key.equals(word)) {
                    return role;
                }
            }
            throw new IllegalArgumentException(
                    "No service role is called " + word + ". There are: mail-adapter, scoring, kernel, curator.");
        }

        /**
         * The role's word in the settings file.
         *
         * @return the word after {@code service.}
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
    public StationSettings {
        services = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(services));
    }

    /**
     * Reads a settings file.
     *
     * @param file the file
     * @return the settings
     * @throws KourierException if the file cannot be read or a value is not what its line needs
     */
    public static StationSettings read(Path file) {
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            properties.load(reader);
        } catch (IOException e) {
            throw new KourierException("The station's settings file cannot be read: " + file, e);
        }
        try {
            Map<ServiceKind, UUID> services = new LinkedHashMap<>();
            for (ServiceKind role : ServiceKind.values()) {
                String value = properties.getProperty("service." + role.key());
                if (value != null && !value.isBlank()) {
                    services.put(role, UUID.fromString(value.strip()));
                }
            }
            return new StationSettings(properties.getProperty("machine", StationHome.machine()).strip(),
                    properties.getProperty("station", file.toAbsolutePath().getParent().getFileName().toString()).strip(),
                    Duration.ofSeconds(Long.parseLong(properties.getProperty("interval.seconds", "5").strip())),
                    Duration.ofSeconds(Long.parseLong(properties.getProperty("quiet.seconds", "10").strip())),
                    Long.parseLong(properties.getProperty("hop.budget", "16").strip()), services);
        } catch (IllegalArgumentException e) {
            throw new KourierException("The station's settings file has a value that cannot be read: " + file, e);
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
        text.append("# The kourier station of this machine. This file holds no credential.\n");
        text.append("machine=").append(machine).append('\n');
        text.append("station=").append(station).append('\n');
        text.append("interval.seconds=").append(interval.toSeconds()).append('\n');
        text.append("quiet.seconds=").append(quietPeriod.toSeconds()).append('\n');
        text.append("hop.budget=").append(hopBudget).append('\n');
        for (Map.Entry<ServiceKind, UUID> service : services.entrySet()) {
            text.append("service.").append(service.getKey().key()).append('=').append(service.getValue()).append('\n');
        }
        try (Writer writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            writer.write(text.toString());
        } catch (IOException e) {
            throw new KourierException("The station's settings file cannot be written: " + file, e);
        }
    }
}
