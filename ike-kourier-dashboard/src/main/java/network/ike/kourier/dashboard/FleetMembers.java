package network.ike.kourier.dashboard;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Which stations the fleet has, kept by the dashboard in a file of its own: a JSON array of
 * {@code {"host": "<machine's host>", "station": "<name>"}}. A file that is missing is a fleet without
 * stations. The file is written whole to a temporary file beside it and then moved into place, so a
 * reader never sees half of it.
 */
public final class FleetMembers {

    /**
     * One station of the fleet, as the file names it.
     *
     * @param host the host of the station's machine, as the fleet's list of machines writes it
     * @param station the station's name on that machine
     */
    public record Member(String host, String station) {

        /**
         * Checks that nothing is missing.
         *
         * @param host the host of the station's machine
         * @param station the station's name
         */
        public Member {
            Objects.requireNonNull(host, "host");
            Objects.requireNonNull(station, "station");
        }

        /**
         * The member that a station of a machine is.
         *
         * @param station the station
         * @return the member
         */
        public static Member of(StationRef station) {
            return new Member(station.machine().host(), station.station());
        }

        /**
         * Whether this member is a given station of a given machine, whatever the case of the host and
         * with or without {@code .local}.
         *
         * @param otherHost a machine's host
         * @param otherStation a station's name
         * @return whether they name the same station
         */
        public boolean is(String otherHost, String otherStation) {
            return station.equals(otherStation) && Machine.plainName(host).equals(Machine.plainName(otherHost));
        }

        /**
         * The member as a person reads it.
         *
         * @return such as "test-1 on kec-studio.local"
         */
        public String label() {
            return station + " on " + host;
        }
    }

    private final Path file;

    /**
     * Keeps the fleet's stations in a file.
     *
     * @param file the file; it and its folder are created when a station is first added
     */
    public FleetMembers(Path file) {
        this.file = Objects.requireNonNull(file, "file");
    }

    /**
     * The file the fleet's stations are kept in unless another is named.
     *
     * @return {@code ~/.ike/kourier/fleet-members.json}
     */
    public static Path defaultFile() {
        return Path.of(System.getProperty("user.home"), StationHome.FOLDER, "fleet-members.json");
    }

    /**
     * The file the fleet's stations are kept in.
     *
     * @return the file
     */
    public Path file() {
        return file;
    }

    /**
     * The stations of the fleet, in the order they were added.
     *
     * @return the stations, empty when the file is missing
     * @throws StationException if the file is there and cannot be read as a list of stations
     */
    public synchronized List<Member> read() throws StationException {
        String text;
        try {
            text = Files.readString(file, StandardCharsets.UTF_8);
        } catch (NoSuchFileException e) {
            return List.of();
        } catch (IOException e) {
            throw new StationException(StationException.Kind.FAILED,
                    "The list of the fleet's stations cannot be read: " + file + " (" + e.getMessage() + ").");
        }
        JsonNode root = Json.parse(text, "the list of the fleet's stations in " + file);
        if (!root.isArray()) {
            throw new StationException(StationException.Kind.UNREADABLE,
                    "Could not read the list of the fleet's stations in " + file + ": it is not a JSON array.");
        }
        List<Member> members = new ArrayList<>();
        for (JsonNode one : root) {
            String host = one.isObject() ? Json.text(one, "host") : null;
            String station = one.isObject() ? Json.text(one, "station") : null;
            if (host == null || host.isBlank() || station == null || station.isBlank()) {
                throw new StationException(StationException.Kind.UNREADABLE, "Could not read the list of the fleet's"
                        + " stations in " + file + ": every entry needs a host and a station.");
            }
            if (members.stream().noneMatch(member -> member.is(host, station))) {
                members.add(new Member(host, station));
            }
        }
        return List.copyOf(members);
    }

    /**
     * Whether a station is in the fleet.
     *
     * @param station the station
     * @return whether the file lists it
     * @throws StationException if the file is there and cannot be read
     */
    public boolean contains(StationRef station) throws StationException {
        return read().stream().anyMatch(member -> member.is(station.machine().host(), station.station()));
    }

    /**
     * Adds a station to the fleet.
     *
     * @param station the station
     * @return whether it was added; false when it was in the fleet already
     * @throws StationException if the file cannot be read or written
     */
    public synchronized boolean add(StationRef station) throws StationException {
        List<Member> members = new ArrayList<>(read());
        if (members.stream().anyMatch(member -> member.is(station.machine().host(), station.station()))) {
            return false;
        }
        members.add(Member.of(station));
        write(members);
        return true;
    }

    /**
     * Takes a station out of the fleet.
     *
     * @param station the station
     * @return whether it was taken out; false when it was not in the fleet
     * @throws StationException if the file cannot be read or written
     */
    public synchronized boolean remove(StationRef station) throws StationException {
        List<Member> members = new ArrayList<>(read());
        if (!members.removeIf(member -> member.is(station.machine().host(), station.station()))) {
            return false;
        }
        write(members);
        return true;
    }

    private void write(List<Member> members) throws StationException {
        ArrayNode array = Json.array();
        for (Member member : members) {
            ObjectNode one = array.addObject();
            one.put("host", member.host());
            one.put("station", member.station());
        }
        Path folder = file.toAbsolutePath().getParent();
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            Files.createDirectories(folder);
            Files.writeString(temporary, Json.write(array) + "\n", StandardCharsets.UTF_8);
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new StationException(StationException.Kind.FAILED,
                    "The list of the fleet's stations cannot be written: " + file + " (" + e.getMessage() + ").");
        }
    }
}
