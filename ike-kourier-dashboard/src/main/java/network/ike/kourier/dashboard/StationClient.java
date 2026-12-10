package network.ike.kourier.dashboard;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Asks the stations of a machine, through the station software's command and nothing else. On this
 * machine the command is run directly; on every other it is run over ssh with the fleet's key,
 * never an agent, a prompt or a password. Every run has a time limit, and every failure is told in
 * plain words with the last lines the command wrote to standard error. What a command reads from
 * its standard input is never put on a command line.
 */
public final class StationClient {

    /** What an argument of the station's command may consist of: a fixed word or a UUID. */
    public static final Pattern ARGUMENT = Pattern.compile("[A-Za-z0-9._:-]+");

    /** What a station may be called. */
    public static final Pattern STATION_NAME = Pattern.compile("[a-z0-9][a-z0-9-]{0,31}");

    /** What a host, as ssh is given it, may consist of. */
    public static final Pattern HOST = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._@:-]*");

    private static final Pattern HOME_PATH = Pattern.compile("[A-Za-z0-9._/-]+");

    private static final String SHELL = "/bin/sh";

    private static final String STATION_OPTION = "--station";

    private final StationAccess access;
    private final Set<String> installing = ConcurrentHashMap.newKeySet();

    /** Creates a client that reaches the real stations. */
    public StationClient() {
        this(StationAccess.standard());
    }

    /**
     * Creates a client.
     *
     * @param access the programs and files it runs and the time it gives them
     */
    public StationClient(StationAccess access) {
        this.access = Objects.requireNonNull(access, "access");
    }

    /**
     * How this client reaches the stations.
     *
     * @return the access
     */
    public StationAccess access() {
        return access;
    }

    /**
     * Why a name is not one a station may have.
     *
     * @param name the name; may be null
     * @return the reason in plain words, or null when the name may be used
     */
    public static String nameProblem(String name) {
        if (name == null || name.isEmpty()) {
            return "A station needs a name.";
        }
        if (!STATION_NAME.matcher(name).matches()) {
            return "\"" + name + "\" is not a name a station may have: a name is up to 32 lower-case letters,"
                    + " digits and hyphens, and does not begin with a hyphen.";
        }
        return null;
    }

    /**
     * The program and arguments that run one command of the station software on a machine: the
     * command itself on this machine, ssh with the remote command as its last argument on any
     * other.
     *
     * @param machine   the machine
     * @param command   the command
     * @param station      the station it acts on; null for a command that acts on none
     * @param arguments what follows the command's word
     * @return the program and its arguments
     * @throws StationException if the host, the station's name or an argument is not of the form it must have
     */
    public List<String> commandLine(Machine machine, StationCommand command, String station, String... arguments)
            throws StationException {
        if (!command.takes(arguments.length)) {
            throw new StationException(StationException.Kind.REFUSED, "Refused: " + command.word() + " takes "
                    + (command.arguments() == StationCommand.ONE_OR_MORE ? "one argument or more"
                    : command.arguments() + " argument(s)") + ", not " + arguments.length + ". Nothing was run.");
        }
        List<String> words = new ArrayList<>();
        if (command.named()) {
            String problem = nameProblem(station);
            if (problem != null) {
                throw new StationException(StationException.Kind.REFUSED, "Refused: " + problem + " Nothing was run.");
            }
            words.add(STATION_OPTION);
            words.add(station);
        } else if (station != null) {
            throw new StationException(StationException.Kind.REFUSED, "Refused: " + command.word()
                    + " does not act on one station. Nothing was run.");
        }
        words.add(command.word());
        words.addAll(List.of(arguments));
        for (String word : words) {
            if (word == null || !ARGUMENT.matcher(word).matches()) {
                throw new StationException(StationException.Kind.REFUSED, "Refused: \"" + word
                        + "\" is not an argument the station's command may be given. Nothing was run.");
            }
        }
        if (machine.local()) {
            List<String> line = new ArrayList<>();
            line.add(access.stationCommand().toString());
            line.addAll(words);
            return List.copyOf(line);
        }
        StringBuilder remote = new StringBuilder("\"$HOME/").append(StationHome.COMMAND).append('"');
        for (String word : words) {
            remote.append(" '").append(word).append('\'');
        }
        return overSsh(machine, remote.toString());
    }

    /**
     * The program and arguments that install the station software on a machine.
     *
     * @param machine the machine
     * @return the program and its arguments
     * @throws StationException if the host or the script's path is not of the form it must have
     */
    public List<String> installLine(Machine machine) throws StationException {
        if (machine.local()) {
            return List.of(SHELL, access.installScript().toString());
        }
        if (!HOME_PATH.matcher(access.remoteInstallScript()).matches() || access.remoteInstallScript().contains("..")) {
            throw new StationException(StationException.Kind.REFUSED, "Refused: \"" + access.remoteInstallScript()
                    + "\" is not a path the install script may have. Nothing was run.");
        }
        return overSsh(machine, SHELL + " \"$HOME/" + access.remoteInstallScript() + "\"");
    }

    private List<String> overSsh(Machine machine, String remoteCommand) throws StationException {
        if (!HOST.matcher(machine.host()).matches()) {
            throw new StationException(StationException.Kind.REFUSED, "Refused: \"" + machine.host()
                    + "\" is not a host name ssh may be given. Nothing was run.");
        }
        return List.of(access.ssh().toString(), "-i", access.fleetKey().toString(),
                "-o", "BatchMode=yes", "-o", "IdentitiesOnly=yes", "-o", "IdentityAgent=none",
                "-o", "ConnectTimeout=5", "--", machine.host(), remoteCommand);
    }

    /**
     * Runs one command of the station software on a machine, with nothing on its standard input, and
     * waits for it.
     *
     * @param machine   the machine
     * @param command   the command
     * @param station      the station it acts on; null for a command that acts on none
     * @param arguments what follows the command's word
     * @return what the command printed to standard output
     * @throws StationException if the command was refused, the machine is unreachable, it has no station
     *                       software, or the command failed or ran past its time limit
     */
    public String run(Machine machine, StationCommand command, String station, String... arguments) throws StationException {
        return send(machine, command, station, null, arguments);
    }

    /**
     * Runs one command of the station software on a machine and waits for it. What it reads goes to
     * its standard input, on this machine directly and on any other through ssh's own standard
     * input, and never onto a command line.
     *
     * @param machine   the machine
     * @param command   the command
     * @param station      the station it acts on; null for a command that acts on none
     * @param input     what the command reads from its standard input; null for nothing
     * @param arguments what follows the command's word
     * @return what the command printed to standard output
     * @throws StationException if the command was refused, the machine is unreachable, it has no station
     *                       software, or the command failed or ran past its time limit
     */
    public String send(Machine machine, StationCommand command, String station, byte[] input, String... arguments)
            throws StationException {
        List<String> line = commandLine(machine, command, station, arguments);
        String what = "\"" + command.word() + "\"" + (station == null ? "" : " for station " + station);
        if (machine.local() && !Files.isRegularFile(access.stationCommand())) {
            throw notInstalled(machine);
        }
        ProcessResult result = ProcessRunner.run(line, access.commandTimeout(), null, input);
        if (result.succeeded()) {
            return result.output();
        }
        if (result.started() && !result.timedOut() && !machine.local() && result.exitCode() != 255
                && (result.exitCode() == 127 || result.errors().contains("No such file"))) {
            throw notInstalled(machine);
        }
        throw failure(machine, "The station's command " + what, access.commandTimeout(), result);
    }

    private static StationException notInstalled(Machine machine) {
        return new StationException(StationException.Kind.NOT_INSTALLED,
                "The station software is not installed on " + machine.host() + ".");
    }

    private StationException failure(Machine machine, String what, Duration timeout, ProcessResult result) {
        String where = " on " + machine.host();
        if (!result.started()) {
            return new StationException(StationException.Kind.FAILED,
                    what + where + " could not be started: " + result.errors().strip());
        }
        String errors = result.lastErrorLines();
        String tail = errors.isEmpty() ? "" : "\n" + errors;
        if (result.timedOut()) {
            return new StationException(StationException.Kind.TIMED_OUT, what + where + " did not finish within "
                    + seconds(timeout) + " and was stopped." + tail);
        }
        if (!machine.local() && result.exitCode() == 255) {
            return new StationException(StationException.Kind.UNREACHABLE,
                    machine.host() + " could not be reached over ssh." + tail);
        }
        return new StationException(StationException.Kind.FAILED,
                what + where + " failed (exit code " + result.exitCode() + ")." + tail);
    }

    private static String seconds(Duration timeout) {
        long millis = timeout.toMillis();
        if (millis % 60_000 == 0 && millis >= 60_000) {
            long minutes = millis / 60_000;
            return minutes + (minutes == 1 ? " minute" : " minutes");
        }
        if (millis % 1000 == 0) {
            long seconds = millis / 1000;
            return seconds + (seconds == 1 ? " second" : " seconds");
        }
        return millis + " milliseconds";
    }

    /**
     * Reads a machine: one run of {@code stations}. A machine that cannot be reached, has no station
     * software, or whose software does not answer is a reading, not an exception.
     *
     * @param machine the machine
     * @return what was found
     */
    public MachineReading read(Machine machine) {
        try {
            return new MachineReading(machine, MachineState.INSTALLED, stations(machine), null);
        } catch (StationException e) {
            MachineState state = switch (e.kind()) {
                case UNREACHABLE -> MachineState.UNREACHABLE;
                case NOT_INSTALLED -> MachineState.NOT_INSTALLED;
                case REFUSED, TIMED_OUT, FAILED, UNREADABLE -> MachineState.FAILED;
            };
            return new MachineReading(machine, state, List.of(),
                    state == MachineState.NOT_INSTALLED ? null : e.getMessage());
        }
    }

    /**
     * The status of every station on a machine.
     *
     * @param machine the machine
     * @return the status of each station, empty when the software is installed and no station exists
     * @throws StationException if the machine could not be asked or its answer could not be read
     */
    public List<StationStatus> stations(Machine machine) throws StationException {
        return StationStatus.parseAll(run(machine, StationCommand.STATIONS, null));
    }

    /**
     * One station's status.
     *
     * @param machine the machine
     * @param station    the station's name
     * @return the status; not {@link StationStatus#initialised()} when the machine has no such station
     * @throws StationException if the station could not be asked or its answer could not be read
     */
    public StationStatus status(Machine machine, String station) throws StationException {
        return StationStatus.parse(run(machine, StationCommand.STATUS, station));
    }

    /**
     * The kouriers a station holds.
     *
     * @param machine the machine
     * @param station    the station's name
     * @return the kouriers
     * @throws StationException if the station could not be asked or its answer could not be read
     */
    public List<KourierRow> kouriers(Machine machine, String station) throws StationException {
        return KourierRow.parseAll(run(machine, StationCommand.KOURIERS, station));
    }

    /**
     * The chain of one kourier, as the station prints it.
     *
     * @param machine the machine
     * @param station    the station's name
     * @param kourier the kourier's UUID
     * @return the text, as is
     * @throws StationException if the station could not be asked, or the UUID is not an argument it may be given
     */
    public String show(Machine machine, String station, String kourier) throws StationException {
        return run(machine, StationCommand.SHOW, station, kourier);
    }

    /**
     * Creates a station whose services play the given roles; changes nothing of a station that exists.
     *
     * @param machine the machine
     * @param station    the station's name
     * @param roles   the roles its services play, one or more
     * @return what the station software printed
     * @throws StationException if no role was given, or the software could not be asked or refused
     */
    public String create(Machine machine, String station, Collection<ServiceKind> roles) throws StationException {
        if (roles == null || roles.isEmpty()) {
            throw new StationException(StationException.Kind.REFUSED,
                    "Refused: a station's services play one role or more. Nothing was run.");
        }
        List<String> words = new ArrayList<>();
        for (ServiceKind role : ServiceKind.values()) {
            if (roles.contains(role)) {
                words.add(role.word());
            }
        }
        return run(machine, StationCommand.CREATE, station, words.toArray(String[]::new)).strip();
    }

    /**
     * A station's card, as the JSON object the station prints.
     *
     * @param machine the machine
     * @param station    the station's name
     * @return the JSON
     * @throws StationException if the station could not be asked
     */
    public String card(Machine machine, String station) throws StationException {
        return run(machine, StationCommand.CARD, station);
    }

    /**
     * Gives a station the fleet's configuration, on the command's standard input. A running station
     * starts again by itself.
     *
     * @param machine       the machine
     * @param station          the station's name
     * @param configuration the fleet's configuration, as JSON
     * @return what the station printed
     * @throws StationException if the station could not be asked or refused the configuration
     */
    public String applyFleet(Machine machine, String station, String configuration) throws StationException {
        Objects.requireNonNull(configuration, "configuration");
        return send(machine, StationCommand.APPLY_FLEET, station, configuration.getBytes(StandardCharsets.UTF_8)).strip();
    }

    /**
     * Starts a station.
     *
     * @param machine the machine
     * @param station    the station's name
     * @return what the station printed
     * @throws StationException if the station could not be asked or did not start
     */
    public String start(Machine machine, String station) throws StationException {
        return run(machine, StationCommand.START, station).strip();
    }

    /**
     * Stops a station.
     *
     * @param machine the machine
     * @param station    the station's name
     * @return what the station printed
     * @throws StationException if the station could not be asked or did not stop
     */
    public String stop(Machine machine, String station) throws StationException {
        return run(machine, StationCommand.STOP, station).strip();
    }

    /**
     * Deletes a stopped station with its keys and kouriers. A running station refuses.
     *
     * @param machine the machine
     * @param station    the station's name
     * @return what the station printed
     * @throws StationException if the station could not be asked or refused
     */
    public String remove(Machine machine, String station) throws StationException {
        return run(machine, StationCommand.REMOVE, station).strip();
    }

    /**
     * Puts one standard test agent into a station. Only a station with a service that takes mail in can.
     *
     * @param machine the machine
     * @param station    the station's name
     * @param agent   the agent's word: failsafe, approval, information, junk or critical
     * @return the UUID of the agent's kourier
     * @throws StationException if the station could not be asked or refused
     */
    public String launchTest(Machine machine, String station, String agent) throws StationException {
        return run(machine, StationCommand.LAUNCH_TEST, station, agent).strip();
    }

    /**
     * Builds and installs the station software on a machine, from the source that machine has. It can
     * take minutes. A second install on a machine where one is under way is refused.
     *
     * @param machine the machine
     * @param lines   told each line the install prints as it arrives; null when nobody is watching
     * @return everything the install printed to standard output
     * @throws StationException if an install is under way there, the machine is unreachable, the
     *                       script is missing, or the install failed or ran past its time limit
     */
    public String install(Machine machine, Consumer<String> lines) throws StationException {
        List<String> line = installLine(machine);
        if (!installing.add(machine.host())) {
            throw new StationException(StationException.Kind.REFUSED,
                    "An install is already under way on " + machine.host() + ". Nothing was run.");
        }
        try {
            if (machine.local() && !Files.isRegularFile(access.installScript())) {
                throw new StationException(StationException.Kind.FAILED, "The install script is not on " + machine.host()
                        + ": " + access.installScript() + " is missing.");
            }
            ProcessResult result = ProcessRunner.run(line, access.installTimeout(), lines);
            if (result.succeeded()) {
                return result.output();
            }
            throw failure(machine, "The install", access.installTimeout(), result);
        } finally {
            installing.remove(machine.host());
        }
    }
}
