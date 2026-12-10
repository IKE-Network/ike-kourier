package network.ike.kourier.node.app;

import network.ike.kourier.KourierException;
import network.ike.kourier.node.app.NodeSettings.Role;
import network.ike.kourier.runner.PassReport;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * The node software's command, {@code kourier}: what a person, a launchd agent and the Kourier
 * Dashboard run on a machine. A machine holds any number of named nodes.
 *
 * <ul>
 * <li>{@code nodes}: a JSON array with the status of every node on the machine.</li>
 * <li>{@code --node <name> create <role>...}: creates a node whose stations play the roles
 * {@code mail-adapter}, {@code scoring}, {@code kernel}, {@code curator}; changes nothing of a
 * node that exists.</li>
 * <li>{@code --node <name> card}: the node's card as JSON: its delivery folder and its
 * stations' public keys.</li>
 * <li>{@code --node <name> apply-fleet}: reads a fleet configuration from standard input, keeps
 * it, writes the node's registry from it, and starts a running node again so it takes
 * effect.</li>
 * <li>{@code --node <name> status}, {@code kouriers}, {@code show <kourier>}: what the node
 * holds.</li>
 * <li>{@code --node <name> start}, {@code stop}: load and unload the launchd agent that runs
 * the node.</li>
 * <li>{@code --node <name> run}: runs the node in this process until it is ended.</li>
 * <li>{@code --node <name> launch-test <agent>}: gives the node one standard test agent.</li>
 * <li>{@code --node <name> remove}: deletes a stopped node with its keys and kouriers.</li>
 * </ul>
 *
 * <p>An answer goes to standard output and the exit code is 0; a failure is one line on
 * standard error and the exit code is 1, or 2 for a command that is not understood.
 */
public final class NodeCommand {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private NodeCommand() {
    }

    /**
     * Runs the command and ends the process with its exit code.
     *
     * @param args the command and its arguments
     */
    public static void main(String[] args) {
        int exit = run(args, KourierRoot.resolve(), null, System.in, System.out, System.err);
        System.out.flush();
        System.exit(exit);
    }

    /**
     * Runs the command.
     *
     * @param args   the command and its arguments
     * @param root   the machine's kourier folder
     * @param agents gives the launchd agent of a node, or null for the person's own
     * @param in     where a fleet configuration is read from
     * @param out    where an answer goes
     * @param err    where a failure goes
     * @return the exit code
     */
    public static int run(String[] args, KourierRoot root, Function<NodeHome, LaunchAgent> agents, InputStream in,
                          PrintStream out, PrintStream err) {
        Function<NodeHome, LaunchAgent> agentOf = agents != null ? agents
                : home -> LaunchAgent.standard(home.name());
        List<String> words = new ArrayList<>(Arrays.asList(args));
        try {
            if (words.equals(List.of("nodes"))) {
                out.println(NodeInspection.nodes(root, agentOf, version()));
                return 0;
            }
            if (words.size() < 3 || !words.get(0).equals("--node")) {
                err.println(usage());
                return 2;
            }
            NodeHome home = root.node(words.get(1));
            String command = words.get(2);
            List<String> rest = words.subList(3, words.size());
            if (!command.equals("create") && !command.equals("status") && !command.equals("kouriers")
                    && !home.initialised()) {
                throw new KourierException("This machine has no node called " + home.name() + ".");
            }
            switch (command) {
                case "create" -> {
                    if (rest.isEmpty() && !home.initialised()) {
                        err.println(usage());
                        return 2;
                    }
                    List<Role> roles = new ArrayList<>();
                    for (String word : rest) {
                        roles.add(Role.of(word));
                    }
                    NodeSettings settings = NodeSetup.create(home, roles, Instant.now());
                    List<String> played = new ArrayList<>();
                    for (Role role : settings.stations().keySet()) {
                        played.add(role.key());
                    }
                    out.println("Node " + settings.node() + " of " + settings.machine() + " has the stations "
                            + String.join(", ", played) + ".");
                }
                case "card" -> {
                    ObjectNode card = JSON.createObjectNode();
                    NodeCard.of(home, "").write(card);
                    out.println(JSON.writeValueAsString(card));
                }
                case "apply-fleet" -> {
                    FleetConfiguration fleet = FleetConfiguration.parse(
                            new String(in.readAllBytes(), StandardCharsets.UTF_8));
                    fleet.apply(home, Instant.now());
                    LaunchAgent agent = agentOf.apply(home);
                    boolean restarted = agent.loaded();
                    if (restarted) {
                        // A running node reads its curators once, when it starts.
                        agent.start(root, home);
                    }
                    out.println("Node " + home.name() + " has the configuration of a fleet of "
                            + fleet.nodes().size() + (restarted ? " and was started again." : "."));
                }
                case "status" -> out.println(NodeInspection.status(home, agentOf.apply(home), version()));
                case "kouriers" -> out.println(NodeInspection.kouriers(home));
                case "show" -> {
                    if (rest.size() != 1) {
                        err.println(usage());
                        return 2;
                    }
                    out.print(NodeInspection.show(home, UUID.fromString(rest.get(0))));
                }
                case "start" -> {
                    agentOf.apply(home).start(root, home);
                    out.println("Node " + home.name() + " is started. Its output goes to " + home.log() + ".");
                }
                case "stop" -> out.println(agentOf.apply(home).stop()
                        ? "Node " + home.name() + " is stopped." : "Node " + home.name() + " was not running.");
                case "run" -> runNode(home, out);
                case "launch-test" -> {
                    if (rest.size() != 1) {
                        err.println(usage());
                        return 2;
                    }
                    out.println(ExampleKourier.launch(home, Instant.now(), TestAgent.of(rest.get(0))));
                }
                case "remove" -> {
                    LaunchAgent agent = agentOf.apply(home);
                    if (agent.loaded() || NodeInspection.isRunning(home)) {
                        throw new KourierException("Node " + home.name() + " is running. Stop it before removing it.");
                    }
                    agent.stop();
                    delete(home.folder());
                    out.println("Node " + home.name() + " is removed, with its keys and its kouriers.");
                }
                default -> {
                    err.println(usage());
                    return 2;
                }
            }
            return 0;
        } catch (IllegalArgumentException | KourierException e) {
            err.println(e.getMessage());
            return 1;
        } catch (IOException e) {
            err.println("The command could not read or write: " + e.getMessage());
            return 1;
        }
    }

    private static void delete(Path folder) throws IOException {
        try (Stream<Path> paths = Files.walk(folder)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }

    /** Runs the node until the process is told to end, then removes its status file. */
    private static void runNode(NodeHome home, PrintStream out) {
        NodeService service = new NodeService(home);
        CountDownLatch ended = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            service.close();
            ended.countDown();
        }, "kourier-node-stop"));
        out.println(Instant.now() + " Node " + service.settings().node() + " of " + service.settings().machine()
                + " is running.");
        service.start(report -> log(report, out));
        try {
            ended.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** One line for a pass that did something; nothing for a quiet pass. */
    private static void log(PassReport report, PrintStream out) {
        if (report.quiet() && report.failures().isEmpty()) {
            return;
        }
        out.println(report.now() + " took in " + report.takenIn().size() + ", wrote "
                + report.contributions().size() + ", delivered " + report.deliveries().size() + ", failures "
                + report.failures().size());
        for (PassReport.Failure failure : report.failures()) {
            out.println(report.now() + "   " + failure.stage() + ": " + failure.message());
        }
        out.flush();
    }

    /**
     * The version of the node software.
     *
     * @return the version the jar's manifest gives, or {@code development} outside a jar
     */
    public static String version() {
        String version = NodeCommand.class.getPackage().getImplementationVersion();
        return version == null ? "development" : version;
    }

    private static String usage() {
        return """
                Usage: kourier nodes
                       kourier --node <name> create <role>...     roles: mail-adapter scoring kernel curator
                       kourier --node <name> card | apply-fleet | status | kouriers | show <kourier>
                       kourier --node <name> start | stop | run | remove
                       kourier --node <name> launch-test failsafe | approval | information | junk | critical""";
    }
}
