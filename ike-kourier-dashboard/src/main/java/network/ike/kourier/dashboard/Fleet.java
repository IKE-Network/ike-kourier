package network.ike.kourier.dashboard;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * The machines of the fleet: the lines of {@code ~/ike-dev/scripts/peers.conf}, one host on each,
 * with the machine the dashboard runs on recognised among them, or added when it is not listed.
 * When the file is missing the fleet is this machine alone.
 */
public final class Fleet {

    /** What a command names this machine by, whatever {@code peers.conf} calls it. */
    public static final String LOCAL = "local";

    private final Path peersFile;
    private final List<Machine> machines;
    private final boolean localListed;

    /** Reads the fleet from {@code ~/ike-dev/scripts/peers.conf}. */
    public Fleet() {
        this(defaultPeersFile());
    }

    /**
     * Reads the fleet from a file, asking the machine for its own name.
     *
     * @param peersFile the file that lists the hosts, one on each line
     */
    public Fleet(Path peersFile) {
        this(peersFile, new LocalHostName());
    }

    /**
     * Reads the fleet from a file.
     *
     * @param peersFile the file that lists the hosts, one on each line
     * @param localName answers the name of the machine the dashboard runs on
     * @throws UncheckedIOException if the file is there and cannot be read
     */
    public Fleet(Path peersFile, Supplier<String> localName) {
        this.peersFile = peersFile;
        String own = localName.get().strip();
        String ownPlain = Machine.plainName(own);
        List<Machine> read = new ArrayList<>();
        boolean found = false;
        for (String host : hosts(peersFile)) {
            if (read.stream().anyMatch(machine -> machine.host().equals(host))) {
                continue;
            }
            boolean local = !found && Machine.plainName(host).equals(ownPlain);
            found |= local;
            read.add(new Machine(host, local));
        }
        if (!found) {
            read.add(new Machine(own, true));
        }
        this.machines = List.copyOf(read);
        this.localListed = found;
    }

    /**
     * The name by which the other machines reach a machine over ssh: its host as the peers file
     * writes it, and for this machine when the file does not list it, its local host name with
     * {@code .local}.
     *
     * @param machine a machine of this fleet
     * @return the name a fleet's configuration gives for the stations on that machine
     */
    public String hostForOthers(Machine machine) {
        String host = machine.host();
        if (machine.local() && !localListed && !host.toLowerCase(java.util.Locale.ROOT).endsWith(".local")) {
            return host + ".local";
        }
        return host;
    }

    /**
     * The file the fleet is read from unless another is named.
     *
     * @return {@code ~/ike-dev/scripts/peers.conf}
     */
    public static Path defaultPeersFile() {
        return Path.of(System.getProperty("user.home"), "ike-dev", "scripts", "peers.conf");
    }

    /**
     * The hosts a peers file lists: one on each line, without blank lines, comments from a
     * {@code #} to the end of the line, or anything after the first word.
     *
     * @param peersFile the file
     * @return the hosts in the file's order, empty when the file is missing
     * @throws UncheckedIOException if the file is there and cannot be read
     */
    public static List<String> hosts(Path peersFile) {
        List<String> lines;
        try {
            lines = Files.readAllLines(peersFile, StandardCharsets.UTF_8);
        } catch (NoSuchFileException e) {
            return List.of();
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + peersFile, e);
        }
        List<String> hosts = new ArrayList<>();
        for (String line : lines) {
            int comment = line.indexOf('#');
            String text = (comment >= 0 ? line.substring(0, comment) : line).strip();
            if (!text.isEmpty()) {
                hosts.add(text.split("\\s+")[0]);
            }
        }
        return hosts;
    }

    /**
     * The file this fleet was read from.
     *
     * @return the peers file
     */
    public Path peersFile() {
        return peersFile;
    }

    /**
     * The machines, in the file's order.
     *
     * @return the machines, exactly one of them this machine
     */
    public List<Machine> machines() {
        return machines;
    }

    /**
     * The machine the dashboard runs on.
     *
     * @return this machine
     */
    public Machine local() {
        return machines.stream().filter(Machine::local).findFirst().orElseThrow();
    }

    /**
     * Finds a machine by what a person typed: {@code local} for this machine, or a host as the
     * peers file writes it, in any case and with or without {@code .local}.
     *
     * @param name what was typed
     * @return the machine, empty when the fleet has none by that name
     */
    public Optional<Machine> find(String name) {
        if (name == null || name.isBlank()) {
            return Optional.empty();
        }
        if (LOCAL.equalsIgnoreCase(name.strip())) {
            return Optional.of(local());
        }
        String plain = Machine.plainName(name);
        return machines.stream().filter(machine -> Machine.plainName(machine.host()).equals(plain)).findFirst();
    }
}
