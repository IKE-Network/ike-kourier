package network.ike.kourier.station.app;

import network.ike.kourier.KourierException;
import network.ike.kourier.station.app.StationSettings.ServiceKind;
import network.ike.kourier.runner.PassReport;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import network.ike.kourier.mail.pictures.PictureFetcher;
import java.io.UncheckedIOException;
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
 * The station software's command, {@code kourier}: what a person, a launchd agent and the Kourier
 * Dashboard run on a machine. A machine holds any number of named stations.
 *
 * <ul>
 * <li>{@code stations}: a JSON array with the status of every station on the machine.</li>
 * <li>{@code --station <name> create <service>...}: creates a station whose services play the roles
 * {@code mail-adapter}, {@code scoring}, {@code kernel}, {@code curator}; changes nothing of a
 * station that exists.</li>
 * <li>{@code --station <name> card}: the station's card as JSON: its delivery folder and its
 * services' public keys.</li>
 * <li>{@code --station <name> apply-fleet}: reads a fleet configuration from standard input, keeps
 * it, writes the station's registry from it, and starts a running station again so it takes
 * effect.</li>
 * <li>{@code --station <name> status}, {@code kouriers}, {@code show <kourier>}: what the station
 * holds.</li>
 * <li>{@code --station <name> start}, {@code stop}: load and unload the launchd agent that runs
 * the station.</li>
 * <li>{@code --station <name> run}: runs the station in this process until it is ended.</li>
 * <li>{@code --station <name> launch-test <agent>}: gives the station one standard test agent.</li>
 * <li>{@code --station <name> mail-connect <account> <host> <user> [<folder>...]}: sets the station
 * to read a mailbox, and reads nothing; {@code mail-status}: how its reading stands;
 * {@code mail-check [<days>]}: signs in and counts, launching nothing; {@code mail-disconnect}: the
 * station reads no mailbox any more.</li>
 * <li>{@code --station <name> remove}: deletes a stopped station with its keys and kouriers.</li>
 * </ul>
 *
 * <p>An answer goes to standard output and the exit code is 0; a failure is one line on
 * standard error and the exit code is 1, or 2 for a command that is not understood.
 */
public final class StationCommand {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private StationCommand() {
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
     * @param agents gives the launchd agent of a station, or null for the person's own
     * @param in     where a fleet configuration is read from
     * @param out    where an answer goes
     * @param err    where a failure goes
     * @return the exit code
     */
    public static int run(String[] args, KourierRoot root, Function<StationHome, LaunchAgent> agents, InputStream in,
                          PrintStream out, PrintStream err) {
        return run(args, root, agents, null, in, out, err);
    }

    /**
     * Runs the command, reading a mailbox's password with a given {@code security} executable.
     *
     * @param args     the command and its arguments
     * @param root     the machine's kourier folder
     * @param agents   gives the launchd agent of a station, or null for the person's own
     * @param security the {@code security} executable, or null for the system's
     * @param in       where a fleet configuration is read from
     * @param out      where an answer goes
     * @param err      where a failure goes
     * @return the exit code
     */
    static int run(String[] args, KourierRoot root, Function<StationHome, LaunchAgent> agents, String security,
                   InputStream in, PrintStream out, PrintStream err) {
        return run(args, root, agents, security, null, in, out, err);
    }

    /**
     * Runs the command, reading a mailbox's password and the address book with given executables.
     *
     * @param args      the command and its arguments
     * @param root      the machine's kourier folder
     * @param agents    gives the launchd agent of a station, or null for the person's own
     * @param security  the {@code security} executable, or null for the system's
     * @param osascript the {@code osascript} executable, or null for the system's
     * @param in        where a fleet configuration, a reason or a list of senders is read from
     * @param out       where an answer goes
     * @param err       where a failure goes
     * @return the exit code
     */
    static int run(String[] args, KourierRoot root, Function<StationHome, LaunchAgent> agents, String security,
                   String osascript, InputStream in, PrintStream out, PrintStream err) {
        Function<StationHome, LaunchAgent> agentOf = agents != null ? agents
                : home -> LaunchAgent.standard(home.name());
        List<String> words = new ArrayList<>(Arrays.asList(args));
        try {
            if (words.equals(List.of("stations"))) {
                out.println(StationInspection.stations(root, agentOf, version()));
                return 0;
            }
            if (words.size() < 3 || !words.get(0).equals("--station")) {
                err.println(usage());
                return 2;
            }
            StationHome home = root.station(words.get(1));
            String command = words.get(2);
            List<String> rest = words.subList(3, words.size());
            if (!command.equals("create") && !command.equals("status") && !command.equals("kouriers")
                    && !home.initialised()) {
                throw new KourierException("This machine has no station called " + home.name() + ".");
            }
            switch (command) {
                case "create" -> {
                    if (rest.isEmpty() && !home.initialised()) {
                        err.println(usage());
                        return 2;
                    }
                    List<ServiceKind> roles = new ArrayList<>();
                    for (String word : rest) {
                        roles.add(ServiceKind.of(word));
                    }
                    StationSettings settings = StationSetup.create(home, roles, Instant.now());
                    List<String> played = new ArrayList<>();
                    for (ServiceKind role : settings.services().keySet()) {
                        played.add(role.key());
                    }
                    out.println("Station " + settings.station() + " of " + settings.machine() + " has the services "
                            + String.join(", ", played) + ".");
                }
                case "card" -> {
                    ObjectNode card = JSON.createObjectNode();
                    StationCard.of(home, "").write(card);
                    out.println(JSON.writeValueAsString(card));
                }
                case "apply-fleet" -> {
                    FleetConfiguration fleet = FleetConfiguration.parse(
                            new String(in.readAllBytes(), StandardCharsets.UTF_8));
                    fleet.apply(home, Instant.now());
                    LaunchAgent agent = agentOf.apply(home);
                    boolean restarted = agent.loaded();
                    if (restarted) {
                        // A running station reads its curators once, when it starts.
                        agent.start(root, home);
                    }
                    out.println("Station " + home.name() + " has the configuration of a fleet of "
                            + fleet.stations().size() + (restarted ? " and was started again." : "."));
                }
                case "status" -> out.println(StationInspection.status(home, agentOf.apply(home), version()));
                case "kouriers" -> out.println(StationInspection.kouriers(home));
                case "show" -> {
                    if (rest.size() != 1) {
                        err.println(usage());
                        return 2;
                    }
                    out.print(StationInspection.show(home, UUID.fromString(rest.get(0))));
                }
                case "curator-waiting" -> out.println(StationCurator.waiting(home));
                case "curator-decide" -> {
                    if (rest.size() < 2) {
                        err.println(usage());
                        return 2;
                    }
                    List<String> decision = rest.subList(1, rest.size());
                    String reason = decision.getFirst().equals("ask-again")
                            ? new String(in.readAllBytes(), StandardCharsets.UTF_8) : null;
                    out.println(StationCurator.decide(home, UUID.fromString(rest.getFirst()), decision, reason,
                            Instant.now()));
                }
                case "curator-pictures" -> {
                    boolean load = rest.size() == 2 && rest.get(1).equals("load");
                    if (rest.isEmpty() || rest.size() > 2 || (rest.size() == 2 && !load)) {
                        err.println(usage());
                        return 2;
                    }
                    out.println(StationPictures.answer(home, UUID.fromString(rest.getFirst()), load,
                            PictureFetcher::ofTheInternet));
                }
                case "safe-senders" -> out.println(StationPictures.senders(home, rest, () -> {
                    try {
                        return new String(in.readAllBytes(), StandardCharsets.UTF_8);
                    } catch (IOException e) {
                        throw new UncheckedIOException("The senders could not be read from standard input.", e);
                    }
                }, osascript));
                case "start" -> {
                    agentOf.apply(home).start(root, home);
                    out.println("Station " + home.name() + " is started. Its output goes to " + home.log() + ".");
                }
                case "stop" -> out.println(agentOf.apply(home).stop()
                        ? "Station " + home.name() + " is stopped." : "Station " + home.name() + " was not running.");
                case "run" -> runStation(home, out);
                case "launch-test" -> {
                    if (rest.size() != 1) {
                        err.println(usage());
                        return 2;
                    }
                    out.println(ExampleKourier.launch(home, Instant.now(), TestAgent.of(rest.get(0))));
                }
                case "mail-connect" -> {
                    if (rest.size() < 3) {
                        err.println(usage());
                        return 2;
                    }
                    out.println(StationMailbox.connect(home, rest.get(0), rest.get(1), rest.get(2),
                            List.copyOf(rest.subList(3, rest.size())), Instant.now()));
                }
                case "mail-status" -> out.println(StationMailbox.status(home, security));
                case "mail-check" -> {
                    if (rest.size() > 1) {
                        err.println(usage());
                        return 2;
                    }
                    int days = 1;
                    if (!rest.isEmpty()) {
                        try {
                            days = Integer.parseInt(rest.get(0));
                        } catch (NumberFormatException e) {
                            throw new IllegalArgumentException(
                                    "mail-check takes a number of days, not " + rest.get(0) + ".");
                        }
                    }
                    out.print(StationMailbox.check(home, days, security, Instant.now()));
                }
                case "mail-disconnect" -> {
                    String said = StationMailbox.disconnect(home);
                    LaunchAgent agent = agentOf.apply(home);
                    boolean restarted = agent.loaded();
                    if (restarted) {
                        // A running station reads its mail file once, when it starts.
                        agent.start(root, home);
                    }
                    out.println(said + (restarted ? "\nThe station was started again." : ""));
                }
                case "remove" -> {
                    LaunchAgent agent = agentOf.apply(home);
                    if (agent.loaded() || StationInspection.isRunning(home)) {
                        throw new KourierException("Station " + home.name() + " is running. Stop it before removing it.");
                    }
                    agent.stop();
                    delete(home.folder());
                    out.println("Station " + home.name() + " is removed, with its keys and its kouriers.");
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

    /** Runs the station until the process is told to end, then removes its status file. */
    private static void runStation(StationHome home, PrintStream out) {
        StationProgram program = new StationProgram(home);
        CountDownLatch ended = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            program.close();
            ended.countDown();
        }, "kourier-station-stop"));
        out.println(Instant.now() + " Station " + program.settings().station() + " of " + program.settings().machine()
                + " is running.");
        program.start(report -> log(report, out));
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
     * The version of the station software.
     *
     * @return the version the jar's manifest gives, or {@code development} outside a jar
     */
    public static String version() {
        String version = StationCommand.class.getPackage().getImplementationVersion();
        return version == null ? "development" : version;
    }

    private static String usage() {
        return """
                Usage: kourier stations
                       kourier --station <name> create <service>...  services: mail-adapter scoring kernel curator
                       kourier --station <name> card | apply-fleet | status | kouriers | show <kourier>
                       kourier --station <name> curator-waiting
                       kourier --station <name> curator-decide <kourier> accept <recommendation> | choose <disposition>
                                                                         | dismiss | ask-again <recommendation>
                                                (ask-again reads the reason from standard input)
                       kourier --station <name> curator-pictures <kourier> [load]
                       kourier --station <name> safe-senders [add | remove [<address> | @<domain>]...] | contacts
                                                (add and remove read the senders from standard input when none is given)
                       kourier --station <name> start | stop | run | remove
                       kourier --station <name> launch-test failsafe | approval | information | junk | critical
                       kourier --station <name> mail-connect <account> <host> <user> [<folder>...]
                       kourier --station <name> mail-status | mail-check [<days>] | mail-disconnect""";
    }
}
