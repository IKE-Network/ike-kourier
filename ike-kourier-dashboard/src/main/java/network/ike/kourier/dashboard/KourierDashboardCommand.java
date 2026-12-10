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
 * fleet                               every machine, its nodes, their states and which are in the fleet
 * nodes &lt;host&gt;                        one machine and its nodes
 * status &lt;host&gt; &lt;node&gt;                one node, in full
 * kouriers &lt;host&gt; &lt;node&gt;              the kouriers that node holds, one on each line
 * show &lt;host&gt; &lt;node&gt; &lt;kourier&gt;        the chain of one kourier, as the node prints it
 * install &lt;host&gt;                      build and install the node software from the source on that machine
 * create-test-fleet                   two nodes on this Mac that play every role, in the fleet and started
 * add-node &lt;host&gt; &lt;node&gt; &lt;role&gt;...    create a node, add it to the fleet, start it
 * join &lt;host&gt; &lt;node&gt;                  add a node that exists to the fleet
 * leave &lt;host&gt; &lt;node&gt;                 take a node out of the fleet, without deleting it
 * remove-node &lt;host&gt; &lt;node&gt; --yes     delete a node with its keys and kouriers
 * start &lt;host&gt; &lt;node&gt;                 start a node
 * stop &lt;host&gt; &lt;node&gt;                  stop a node
 * apply                               give every node of the fleet the fleet's configuration
 * update-fleet                        reinstall the node software everywhere and restart the running nodes
 * self-update --check                 say whether a newer dashboard is released on GitHub
 * launch-test &lt;host&gt; &lt;node&gt; &lt;agent&gt;   give a node one standard test agent
 * </pre>
 *
 * <p>{@code <host>} is a host as {@code peers.conf} writes it, or {@code local} for this machine.
 * A role is one of {@code mail-adapter}, {@code scoring}, {@code kernel}, {@code curator}; an agent
 * one of {@code failsafe}, {@code approval}, {@code information}, {@code junk}, {@code critical}.
 * The exit code is 0 when what was asked was done, 1 when a machine or a node failed, and 2 for a
 * command that could not be understood, which includes {@code remove-node} without {@code --yes}.
 * {@code fleet} succeeds whatever the states it reports.
 */
public final class KourierDashboardCommand {

    /** The exit code of a command that did what was asked. */
    public static final int DONE = 0;

    /** The exit code when a machine or a node failed. */
    public static final int FAILED = 1;

    /** The exit code of a command that could not be understood. */
    public static final int MISUSED = 2;

    /** What {@code remove-node} must be given before it deletes anything. */
    public static final String YES = "--yes";

    /** What {@code self-update} must be given: it only checks. */
    public static final String CHECK = "--check";

    private static final String USAGE = """
            usage: fleet | nodes <host> | status <host> <node> | kouriers <host> <node>
                   | show <host> <node> <kourier> | install <host>
                   | create-test-fleet | add-node <host> <node> <role>... | join <host> <node>
                   | leave <host> <node> | remove-node <host> <node> --yes
                   | start <host> <node> | stop <host> <node> | apply | update-fleet
                   | self-update --check
                   | launch-test <host> <node> <agent>
            <host> is a host of peers.conf, or "local" for this machine.
            <role> is mail-adapter, scoring, kernel or curator.
            <agent> is failsafe, approval, information, junk or critical.""";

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
            code = run(args, System.out, System.err, new Fleet(), new NodeClient(),
                    new FleetMembers(FleetMembers.defaultFile()), ZoneId.systemDefault());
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
     * @param args    the command and its arguments
     * @param out     where answers are printed
     * @param err     where failures are printed
     * @param fleet   the machines
     * @param client  asks their nodes
     * @param members which nodes the fleet has
     * @param zone    the zone times are shown in
     * @return the exit code
     */
    public static int run(String[] args, PrintStream out, PrintStream err, Fleet fleet, NodeClient client,
                          FleetMembers members, ZoneId zone) {
        if (args.length == 0) {
            err.println(USAGE);
            return MISUSED;
        }
        String command = args[0];
        boolean understood = switch (command) {
            case "fleet", "apply", "create-test-fleet", "update-fleet" -> args.length == 1;
            case "self-update" -> args.length == 2 && args[1].equals(CHECK);
            case "nodes", "install" -> args.length == 2;
            case "status", "kouriers", "start", "stop", "join", "leave" -> args.length == 3;
            case "show", "launch-test" -> args.length == 4;
            case "add-node" -> args.length >= 4;
            case "remove-node" -> args.length == 3 || (args.length == 4 && args[3].equals(YES));
            default -> false;
        };
        if (!understood) {
            err.println(USAGE);
            return MISUSED;
        }
        FleetOperations operations = new FleetOperations(fleet, client, members);
        try {
            switch (command) {
                case "fleet" -> {
                    return fleet(out, err, fleet, client, members, zone);
                }
                case "apply" -> {
                    return told(out, err, operations.apply());
                }
                case "create-test-fleet" -> {
                    return told(out, err, operations.createTestFleet());
                }
                case "self-update" -> {
                    java.net.http.HttpClient http = java.net.http.HttpClient.newBuilder()
                            .followRedirects(java.net.http.HttpClient.Redirect.NORMAL)
                            .connectTimeout(java.time.Duration.ofSeconds(10)).build();
                    return checkForUpdate(out, err, SelfUpdate.running(), http, SelfUpdate.LATEST);
                }
                case "update-fleet" -> {
                    return told(out, err, operations.updateFleet((machine, line) -> out.println(
                            Machine.plainName(machine.host()) + ": " + line)));
                }
                default -> {
                }
            }
            Optional<Machine> found = fleet.find(args[1]);
            if (found.isEmpty()) {
                err.println("No machine named " + args[1] + " in " + fleet.peersFile() + ". The fleet's machines"
                        + " are: " + fleet.machines().stream().map(Machine::shownName)
                        .collect(Collectors.joining(", ")) + ".");
                return MISUSED;
            }
            Machine machine = found.get();
            if (command.equals("nodes")) {
                return nodes(out, err, client.read(machine), members.read(), zone);
            }
            if (command.equals("install")) {
                client.install(machine, out::println);
                out.println("The node software was installed on " + machine.host() + ".");
                return DONE;
            }
            NodeRef node = new NodeRef(machine, args[2]);
            switch (command) {
                case "status" -> {
                    return status(out, err, node, client.status(machine, node.node()), members.contains(node), zone);
                }
                case "kouriers" -> kouriers(out, client.kouriers(machine, node.node()), zone);
                case "show" -> out.print(client.show(machine, node.node(), args[3]));
                case "start" -> out.println(client.start(machine, node.node()));
                case "stop" -> out.println(client.stop(machine, node.node()));
                case "launch-test" -> out.println(client.launchTest(machine, node.node(),
                        NodeAction.launching(args[3]).testAgent().orElseThrow()));
                case "join" -> {
                    return told(out, err, operations.join(node));
                }
                case "leave" -> {
                    return told(out, err, operations.leave(node));
                }
                case "add-node" -> {
                    List<NodeRole> roles = new ArrayList<>();
                    for (int index = 3; index < args.length; index++) {
                        roles.add(NodeRole.of(args[index]));
                    }
                    return told(out, err, operations.addNode(machine, node.node(), roles));
                }
                case "remove-node" -> {
                    if (args.length != 4) {
                        err.println("Refused: removing node " + node.label() + " deletes its keys and its"
                                + " kouriers, which cannot be recovered. To remove it, add " + YES + ".");
                        return MISUSED;
                    }
                    return told(out, err, operations.removeNode(node));
                }
                default -> throw new IllegalStateException(command);
            }
            return DONE;
        } catch (NodeException e) {
            err.println(e.getMessage());
            return FAILED;
        }
    }

    /**
     * Says which dashboard this is and whether a newer one is released.
     *
     * @param out     where the answer is printed
     * @param err     where a failure is printed
     * @param running the running dashboard, empty when it is not an installed application
     * @param http    asks GitHub; it must follow redirects
     * @param api     where the latest release is asked for
     * @return 0 when GitHub answered, 1 when it could not be asked
     */
    static int checkForUpdate(PrintStream out, PrintStream err, Optional<SelfUpdate.Running> running,
                              java.net.http.HttpClient http, java.net.URI api) {
        out.println("This dashboard: " + running.map(app -> app.version() + " at " + app.bundle())
                .orElse("not an installed application, so it does not update itself"));
        Optional<SelfUpdate.Release> latest;
        try {
            latest = SelfUpdate.latest(http, api);
        } catch (java.io.IOException e) {
            err.println("Could not ask GitHub for the latest release: " + e.getMessage());
            return FAILED;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            err.println("Interrupted while asking GitHub for the latest release.");
            return FAILED;
        }
        if (latest.isEmpty()) {
            out.println("Latest release: none that carries " + SelfUpdate.asset());
            return DONE;
        }
        out.println("Latest release: " + latest.get().version() + " (" + latest.get().page() + ")");
        if (running.isPresent()) {
            out.println(SelfUpdate.compare(latest.get().version(), running.get().version()) > 0
                    ? "A newer dashboard is released; Update and restart in the window installs it."
                    : "This dashboard is the newest.");
        }
        return DONE;
    }

    private static int told(PrintStream out, PrintStream err, FleetOperations.Outcome outcome) {
        (outcome.succeeded() ? out : err).println(outcome.words());
        return outcome.succeeded() ? DONE : FAILED;
    }

    private static int fleet(PrintStream out, PrintStream err, Fleet fleet, NodeClient client, FleetMembers members,
                             ZoneId zone) {
        List<CompletableFuture<MachineReading>> readings = new ArrayList<>();
        for (Machine machine : fleet.machines()) {
            CompletableFuture<MachineReading> reading = new CompletableFuture<>();
            Thread.ofVirtual().start(() -> {
                try {
                    reading.complete(client.read(machine));
                } catch (RuntimeException e) {
                    reading.complete(new MachineReading(machine, MachineState.FAILED, List.of(), e.toString()));
                }
            });
            readings.add(reading);
        }
        List<FleetMembers.Member> listed = List.of();
        String unreadable = null;
        try {
            listed = members.read();
        } catch (NodeException e) {
            unreadable = e.getMessage();
        }
        List<FleetMembers.Member> unseen = new ArrayList<>(listed);
        for (CompletableFuture<MachineReading> waiting : readings) {
            MachineReading reading = waiting.join();
            machine(out, reading, listed, zone);
            for (NodeStatus status : reading.nodes()) {
                unseen.removeIf(member -> member.is(reading.machine().host(), String.valueOf(status.node())));
            }
        }
        for (FleetMembers.Member member : unseen) {
            out.println("In the fleet and not found now: " + member.label());
        }
        if (unreadable != null) {
            err.println(unreadable);
            return FAILED;
        }
        return DONE;
    }

    private static int nodes(PrintStream out, PrintStream err, MachineReading reading,
                             List<FleetMembers.Member> listed, ZoneId zone) {
        if (reading.state() != MachineState.INSTALLED) {
            err.println(MachineWords.machineLine(reading));
            if (reading.failure() != null) {
                err.println(reading.failure());
            }
            return FAILED;
        }
        machine(out, reading, listed, zone);
        return DONE;
    }

    private static void machine(PrintStream out, MachineReading reading, List<FleetMembers.Member> listed,
                                ZoneId zone) {
        out.println(MachineWords.machineLine(reading));
        if (reading.failure() != null) {
            reading.failure().lines().forEach(line -> out.println("    " + line));
        }
        for (NodeStatus status : reading.nodes()) {
            boolean inFleet = listed.stream()
                    .anyMatch(member -> member.is(reading.machine().host(), String.valueOf(status.node())));
            out.println("  " + MachineWords.nodeLine(status, reading.state(), inFleet, zone));
        }
    }

    private static int status(PrintStream out, PrintStream err, NodeRef node, NodeStatus status, boolean inFleet,
                              ZoneId zone) {
        if (!status.initialised()) {
            err.println(node.machine().host() + " has no node called " + node.node() + ".");
            return FAILED;
        }
        out.println(MachineWords.nodeLine(status, MachineState.INSTALLED, inFleet, zone));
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
            lines.add("Machine: " + status.machine());
        }
        if (status.home() != null) {
            lines.add("Folder: " + status.home());
        }
        if (!MachineWords.version(status.version()).isEmpty()) {
            lines.add("Software: " + MachineWords.version(status.version()));
        }
        lines.add("Background service: " + (status.agentInstalled() ? "installed" : "not installed"));
        if (status.running()) {
            lines.add("Running" + (status.pid() == null ? "" : " as process " + status.pid())
                    + (status.startedAt() == null ? "" : " since " + MachineWords.time(status.startedAt(), zone)));
        }
        lines.add("Fleet's configuration: " + (status.inFleet() ? "received" : "not received yet"));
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
