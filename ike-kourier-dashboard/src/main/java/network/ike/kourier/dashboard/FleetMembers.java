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
 * Which nodes the fleet has, kept by the dashboard in a file of its own: a JSON array of
 * {@code {"host": "<machine's host>", "node": "<name>"}}. A file that is missing is a fleet without
 * nodes. The file is written whole to a temporary file beside it and then moved into place, so a
 * reader never sees half of it.
 */
public final class FleetMembers {

    /**
     * One node of the fleet, as the file names it.
     *
     * @param host the host of the node's machine, as the fleet's list of machines writes it
     * @param node the node's name on that machine
     */
    public record Member(String host, String node) {

        /**
         * Checks that nothing is missing.
         *
         * @param host the host of the node's machine
         * @param node the node's name
         */
        public Member {
            Objects.requireNonNull(host, "host");
            Objects.requireNonNull(node, "node");
        }

        /**
         * The member that a node of a machine is.
         *
         * @param node the node
         * @return the member
         */
        public static Member of(NodeRef node) {
            return new Member(node.machine().host(), node.node());
        }

        /**
         * Whether this member is a given node of a given machine, whatever the case of the host and
         * with or without {@code .local}.
         *
         * @param otherHost a machine's host
         * @param otherNode a node's name
         * @return whether they name the same node
         */
        public boolean is(String otherHost, String otherNode) {
            return node.equals(otherNode) && Machine.plainName(host).equals(Machine.plainName(otherHost));
        }

        /**
         * The member as a person reads it.
         *
         * @return such as "test-1 on kec-studio.local"
         */
        public String label() {
            return node + " on " + host;
        }
    }

    private final Path file;

    /**
     * Keeps the fleet's nodes in a file.
     *
     * @param file the file; it and its folder are created when a node is first added
     */
    public FleetMembers(Path file) {
        this.file = Objects.requireNonNull(file, "file");
    }

    /**
     * The file the fleet's nodes are kept in unless another is named.
     *
     * @return {@code ~/.ike/kourier/fleet-members.json}
     */
    public static Path defaultFile() {
        return Path.of(System.getProperty("user.home"), NodeHome.FOLDER, "fleet-members.json");
    }

    /**
     * The file the fleet's nodes are kept in.
     *
     * @return the file
     */
    public Path file() {
        return file;
    }

    /**
     * The nodes of the fleet, in the order they were added.
     *
     * @return the nodes, empty when the file is missing
     * @throws NodeException if the file is there and cannot be read as a list of nodes
     */
    public synchronized List<Member> read() throws NodeException {
        String text;
        try {
            text = Files.readString(file, StandardCharsets.UTF_8);
        } catch (NoSuchFileException e) {
            return List.of();
        } catch (IOException e) {
            throw new NodeException(NodeException.Kind.FAILED,
                    "The list of the fleet's nodes cannot be read: " + file + " (" + e.getMessage() + ").");
        }
        JsonNode root = Json.parse(text, "the list of the fleet's nodes in " + file);
        if (!root.isArray()) {
            throw new NodeException(NodeException.Kind.UNREADABLE,
                    "Could not read the list of the fleet's nodes in " + file + ": it is not a JSON array.");
        }
        List<Member> members = new ArrayList<>();
        for (JsonNode one : root) {
            String host = one.isObject() ? Json.text(one, "host") : null;
            String node = one.isObject() ? Json.text(one, "node") : null;
            if (host == null || host.isBlank() || node == null || node.isBlank()) {
                throw new NodeException(NodeException.Kind.UNREADABLE, "Could not read the list of the fleet's"
                        + " nodes in " + file + ": every entry needs a host and a node.");
            }
            if (members.stream().noneMatch(member -> member.is(host, node))) {
                members.add(new Member(host, node));
            }
        }
        return List.copyOf(members);
    }

    /**
     * Whether a node is in the fleet.
     *
     * @param node the node
     * @return whether the file lists it
     * @throws NodeException if the file is there and cannot be read
     */
    public boolean contains(NodeRef node) throws NodeException {
        return read().stream().anyMatch(member -> member.is(node.machine().host(), node.node()));
    }

    /**
     * Adds a node to the fleet.
     *
     * @param node the node
     * @return whether it was added; false when it was in the fleet already
     * @throws NodeException if the file cannot be read or written
     */
    public synchronized boolean add(NodeRef node) throws NodeException {
        List<Member> members = new ArrayList<>(read());
        if (members.stream().anyMatch(member -> member.is(node.machine().host(), node.node()))) {
            return false;
        }
        members.add(Member.of(node));
        write(members);
        return true;
    }

    /**
     * Takes a node out of the fleet.
     *
     * @param node the node
     * @return whether it was taken out; false when it was not in the fleet
     * @throws NodeException if the file cannot be read or written
     */
    public synchronized boolean remove(NodeRef node) throws NodeException {
        List<Member> members = new ArrayList<>(read());
        if (!members.removeIf(member -> member.is(node.machine().host(), node.node()))) {
            return false;
        }
        write(members);
        return true;
    }

    private void write(List<Member> members) throws NodeException {
        ArrayNode array = Json.array();
        for (Member member : members) {
            ObjectNode one = array.addObject();
            one.put("host", member.host());
            one.put("node", member.node());
        }
        Path folder = file.toAbsolutePath().getParent();
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            Files.createDirectories(folder);
            Files.writeString(temporary, Json.write(array) + "\n", StandardCharsets.UTF_8);
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new NodeException(NodeException.Kind.FAILED,
                    "The list of the fleet's nodes cannot be written: " + file + " (" + e.getMessage() + ").");
        }
    }
}
