package network.ike.kourier.node.app;

import network.ike.kourier.KourierException;
import network.ike.kourier.runner.PassReport;

import java.io.PrintStream;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;

/**
 * The node's command, {@code kourier}: what a person, the launchd agent and the Kourier
 * Dashboard run on a machine.
 *
 * <ul>
 * <li>{@code status}: one JSON object about the node.</li>
 * <li>{@code kouriers}: a JSON array of the kouriers the node holds.</li>
 * <li>{@code show <kourier>}: a readable dump of one kourier's chain.</li>
 * <li>{@code init}: sets the node up; changes nothing that is there.</li>
 * <li>{@code start}, {@code stop}: load and unload the launchd agent that runs the node.</li>
 * <li>{@code run}: runs the node in this process until it is ended. The agent runs this.</li>
 * <li>{@code launch-example}: gives the node one kourier for an invented message.</li>
 * <li>{@code launch-test <agent>}: gives the node one standard test agent: {@code failsafe},
 * {@code approval}, {@code information}, {@code junk} or {@code critical}.</li>
 * </ul>
 *
 * <p>An answer goes to standard output and the exit code is 0; a failure is one line on
 * standard error and the exit code is 1, or 2 for a command that is not understood.
 */
public final class NodeCommand {

    private NodeCommand() {
    }

    /**
     * Runs the command and ends the process with its exit code.
     *
     * @param args the command and its arguments
     */
    public static void main(String[] args) {
        int exit = run(args, NodeHome.resolve(), null, System.out, System.err);
        System.out.flush();
        System.exit(exit);
    }

    /**
     * Runs the command.
     *
     * @param args  the command and its arguments
     * @param home  the node's home
     * @param agent the launchd agent, or null for the person's own
     * @param out   where an answer goes
     * @param err   where a failure goes
     * @return the exit code
     */
    public static int run(String[] args, NodeHome home, LaunchAgent agent, PrintStream out, PrintStream err) {
        if (args.length == 0) {
            err.println(usage());
            return 2;
        }
        try {
            switch (args[0]) {
                case "status" -> out.println(NodeInspection.status(home, agent(agent), version()));
                case "kouriers" -> out.println(NodeInspection.kouriers(home));
                case "show" -> {
                    if (args.length != 2) {
                        err.println(usage());
                        return 2;
                    }
                    out.print(NodeInspection.show(home, UUID.fromString(args[1])));
                }
                case "init" -> {
                    NodeSettings settings = NodeSetup.initialise(home, Instant.now());
                    out.println("The node of " + settings.machine() + " is set up at " + home.folder() + ".");
                }
                case "start" -> {
                    if (!home.initialised()) {
                        throw new KourierException("The node is not set up. Run: kourier init");
                    }
                    agent(agent).start(home);
                    out.println("The node is started. Its output goes to " + home.log() + ".");
                }
                case "stop" -> out.println(agent(agent).stop() ? "The node is stopped." : "The node was not running.");
                case "run" -> runNode(home, out);
                case "launch-example" -> out.println(ExampleKourier.launch(home, Instant.now()));
                case "launch-test" -> {
                    if (args.length != 2) {
                        err.println(usage());
                        return 2;
                    }
                    out.println(ExampleKourier.launch(home, Instant.now(), TestAgent.of(args[1])));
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
        }
    }

    private static LaunchAgent agent(LaunchAgent given) {
        return given != null ? given : LaunchAgent.standard();
    }

    /** Runs the node until the process is told to end, then removes its status file. */
    private static void runNode(NodeHome home, PrintStream out) {
        NodeService service = new NodeService(home);
        CountDownLatch ended = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            service.close();
            ended.countDown();
        }, "kourier-node-stop"));
        out.println(Instant.now() + " The node of " + service.settings().machine() + " is running.");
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
     * The version of the node's software.
     *
     * @return the version the jar's manifest gives, or {@code development} outside a jar
     */
    public static String version() {
        String version = NodeCommand.class.getPackage().getImplementationVersion();
        return version == null ? "development" : version;
    }

    private static String usage() {
        return "Usage: kourier status | kouriers | show <kourier> | init | start | stop | run | launch-example\n"
                + "       kourier launch-test failsafe | approval | information | junk | critical";
    }
}
