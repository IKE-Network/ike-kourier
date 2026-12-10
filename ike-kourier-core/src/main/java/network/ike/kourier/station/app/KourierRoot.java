package network.ike.kourier.station.app;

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
 * The folder that holds a machine's kourier software and its stations: {@code ~/.ike/kourier}
 * unless the environment variable {@code IKE_KOURIER_HOME} names another folder. The software is
 * in {@code app} and {@code bin}; each station has a folder of its own under {@code stations}.
 *
 * @param folder the folder
 */
public record KourierRoot(Path folder) {

    /** The environment variable that names a root other than {@code ~/.ike/kourier}. */
    public static final String VARIABLE = "IKE_KOURIER_HOME";

    /** What a station's name is made of: lower-case letters, digits and hyphens, at most 32. */
    public static final Pattern STATION_NAME = Pattern.compile("[a-z0-9][a-z0-9-]{0,31}");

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
     * The command that runs the station software.
     *
     * @return {@code bin/kourier} in the root
     */
    public Path command() {
        return folder.resolve("bin").resolve("kourier");
    }

    /**
     * The home of a station.
     *
     * @param name the station's name
     * @return the station's home, which may not exist yet
     * @throws IllegalArgumentException if the name is not a station name
     */
    public StationHome station(String name) {
        if (name == null || !STATION_NAME.matcher(name).matches()) {
            throw new IllegalArgumentException(
                    "A station's name is lower-case letters, digits and hyphens, at most 32: " + name);
        }
        return new StationHome(folder.resolve("stations").resolve(name));
    }

    /**
     * The stations that have been created on this machine.
     *
     * @return the homes of the stations that have a settings file, in name order
     */
    public List<StationHome> stations() {
        Path stations = folder.resolve("stations");
        List<StationHome> homes = new ArrayList<>();
        if (!Files.isDirectory(stations)) {
            return homes;
        }
        try (Stream<Path> folders = Files.list(stations)) {
            for (Path one : folders.sorted().toList()) {
                if (STATION_NAME.matcher(one.getFileName().toString()).matches()
                        && Files.isRegularFile(one.resolve("station.properties"))) {
                    homes.add(new StationHome(one));
                }
            }
        } catch (IOException e) {
            throw new KourierException("The stations of " + folder + " cannot be listed.", e);
        }
        return homes;
    }
}
