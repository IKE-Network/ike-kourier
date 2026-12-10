package network.ike.kourier.dashboard;

import java.io.PrintStream;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

/**
 * The dashboard without its window, for scripts, machines without a display, and checking what
 * the window shows:
 *
 * <pre>
 * fleet                    one line for each machine: the state of its node, its counts and version
 * status &lt;host&gt;            the node of one machine, in full
 * kouriers &lt;host&gt;          the kouriers that node holds, one on each line
 * show &lt;host&gt; &lt;kourier&gt;    the chain of one kourier, as the node prints it
 * install &lt;host&gt;           build and install the node from the source on that machine
 * init &lt;host&gt;              create the node's folder, keys and settings
 * start &lt;host&gt;             start the node
 * stop &lt;host&gt;              stop the node
 * </pre>
 *
 * <p>{@code <host>} is a host as {@code peers.conf} writes it, or {@code local} for this machine.
 * The exit code is 0 on success, 1 when the machine or its node failed, and 2 for a command that
 * could not be understood. {@code fleet} succeeds whatever the states it reports; {@code status}
 * succeeds only when the node answered.
 */
public final class KourierDashboardCommand {

    /** The exit code of a command that did what was asked. */
    public static final int DONE = 0;

    /** The exit code when a machine or its node failed. */
    public static final int FAILED = 1;

    /** The exit code of a command that could not be understood. */
    public static final int MISUSED = 2;

    private static final String USAGE = """
            usage: fleet | status <host> | kouriers <host> | show <host> <kourier>
                   | install <host> | init <host> | start <host> | stop <host>
            <host> is a host of peers.conf, or "local" for this machine.""";

    private KourierDashboardCommand() {
    }

    /**
     * Runs one command against the real fleet and exits with its code.
     *
     * @param args the command and its arguments
     */
    public static void main(String[] args) {
        int code;
        try {
            code = run(args, System.out, System.err, new Fleet(), new NodeClient(), ZoneId.systemDefault());
        } catch (RuntimeException e) {
            System.err.println(e.getMessage() == null ? e.toString() : e.getMessage());
            code = FAILED;
        }
        System.out.flush();
        System.exit(code);
    }

    /**
     * Runs one command.
     *
     * @param args   the command and its arguments
     * @param out    where answers are printed
     * @param err    where failures are printed
     * @param fleet  the machines
     * @param client asks their nodes
     * @param zone   the zone times are shown in
     * @return the exit code
     */
    public static int run(String[] args, PrintStream out, PrintStream err, Fleet fleet, NodeClient client,
                          ZoneId zone) {
        if (args.length == 0) {
            err.println(USAGE);
            return MISUSED;
        }
        String command = args[0];
        if (command.equals("fleet")) {
            if (args.length != 1) {
                err.println(USAGE);
                return MISUSED;
            }
            return fleet(out, fleet, client, zone);
        }
        int expected = switch (command) {
            case "status", "kouriers", "install", "init", "start", "stop" -> 2;
            case "show" -> 3;
            default -> -1;
        };
        if (expected != args.length) {
            err.println(USAGE);
            return MISUSED;
        }
        Optional<Machine> found = fleet.find(args[1]);
        if (found.isEmpty()) {
            err.println("No machine named " + args[1] + " in " + fleet.peersFile() + ". The fleet is: "
                    + fleet.machines().stream().map(Machine::shownName).collect(Collectors.joining(", ")) + ".");
            return MISUSED;
        }
        Machine machine = found.get();
        try {
            switch (command) {
                case "status" -> {
                    return status(out, err, client.read(machine), zone);
                }
                case "kouriers" -> kouriers(out, client.kouriers(machine), zone);
                case "show" -> out.print(client.show(machine, args[2]));
                case "install" -> {
                    client.install(machine, out::println);
                    out.println("The node was installed on " + machine.host() + ".");
                }
                case "init" -> out.println(client.init(machine));
                case "start" -> out.println(client.start(machine));
                case "stop" -> out.println(client.stop(machine));
                default -> throw new IllegalStateException(command);
            }
            return DONE;
        } catch (NodeException e) {
            err.println(e.getMessage());
            return FAILED;
        }
    }

    private static int fleet(PrintStream out, Fleet fleet, NodeClient client, ZoneId zone) {
        List<CompletableFuture<MachineReading>> readings = new ArrayList<>();
        for (Machine machine : fleet.machines()) {
            CompletableFuture<MachineReading> reading = new CompletableFuture<>();
            Thread.ofVirtual().start(() -> {
                try {
                    reading.complete(client.read(machine));
                } catch (RuntimeException e) {
                    reading.complete(new MachineReading(machine, NodeState.FAILED, null, e.toString()));
                }
            });
            readings.add(reading);
        }
        for (CompletableFuture<MachineReading> waiting : readings) {
            MachineReading reading = waiting.join();
            out.println(MachineWords.line(reading, zone));
            if (reading.failure() != null) {
                reading.failure().lines().forEach(line -> out.println("    " + line));
            }
        }
        return DONE;
    }

    private static int status(PrintStream out, PrintStream err, MachineReading reading, ZoneId zone) {
        NodeStatus status = reading.status();
        if (status == null) {
            err.println(reading.machine().shownName() + ": " + reading.state().words());
            if (reading.failure() != null) {
                err.println(reading.failure());
            }
            return FAILED;
        }
        out.println(MachineWords.line(reading, zone));
        for (String detail : details(status, zone)) {
            out.println("  " + detail);
        }
        return DONE;
    }

    /**
     * A node's status in full, one fact on each line; the window and {@code status} say the same.
     *
     * @param status the node's status
     * @param zone   the zone times are shown in
     * @return the lines
     */
    public static List<String> details(NodeStatus status, ZoneId zone) {
        List<String> lines = new ArrayList<>();
        if (status.machine() != null) {
            lines.add("Node name: " + status.machine());
        }
        if (status.home() != null) {
            lines.add("Folder: " + status.home());
        }
        lines.add("Background service: " + (status.agentInstalled() ? "installed" : "not installed"));
        if (status.running()) {
            lines.add("Running" + (status.pid() == null ? "" : " as process " + status.pid())
                    + (status.startedAt() == null ? "" : " since " + MachineWords.time(status.startedAt(), zone)));
        }
        lines.add("At rest: " + status.atRest() + (status.atRest() == 1 ? " kourier" : " kouriers"));
        for (String failure : status.lastPassFailures()) {
            lines.add("Failed in the last pass: " + failure);
        }
        if (status.stations().isEmpty()) {
            lines.add("Stations: none");
        }
        for (Station station : status.stations()) {
            lines.add("Station: " + MachineWords.station(station));
        }
        return lines;
    }

    private static void kouriers(PrintStream out, List<KourierRow> rows, ZoneId zone) {
        if (rows.isEmpty()) {
            out.println("No kouriers.");
            return;
        }
        for (KourierRow row : rows) {
            out.println(String.join("\t", row.kourier(), row.stateWords(),
                    row.disposition() == null ? "-" : row.disposition(), row.commitsOfBudget() + " commits",
                    row.rounds() + (row.rounds() == 1 ? " round" : " rounds"),
                    row.lastChange() == null ? "-" : MachineWords.time(row.lastChange(), zone),
                    row.sender(), row.subject()));
        }
    }
}
