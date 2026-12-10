package network.ike.kourier.dashboard;

import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Asks the node of a machine, through the node's command and nothing else. On this machine the
 * command is run directly; on every other it is run over ssh with the fleet's key, never an agent,
 * a prompt or a password. Every run has a time limit, and every failure is told in plain words
 * with the last lines the command wrote to standard error.
 */
public final class NodeClient {

    /** What an argument of the node's command may consist of: a fixed word or a UUID. */
    public static final Pattern ARGUMENT = Pattern.compile("[A-Za-z0-9._:-]+");

    /** What a host, as ssh is given it, may consist of. */
    public static final Pattern HOST = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._@:-]*");

    private static final Pattern HOME_PATH = Pattern.compile("[A-Za-z0-9._/-]+");

    private static final String SHELL = "/bin/sh";

    private final NodeAccess access;
    private final Set<String> installing = ConcurrentHashMap.newKeySet();

    /** Creates a client that reaches the real nodes. */
    public NodeClient() {
        this(NodeAccess.standard());
    }

    /**
     * Creates a client.
     *
     * @param access the programs and files it runs and the time it gives them
     */
    public NodeClient(NodeAccess access) {
        this.access = Objects.requireNonNull(access, "access");
    }

    /**
     * How this client reaches the nodes.
     *
     * @return the access
     */
    public NodeAccess access() {
        return access;
    }

    /**
     * The program and arguments that run one command of a machine's node: the node's command itself
     * on this machine, ssh with the remote command as its last argument on any other.
     *
     * @param machine   the machine
     * @param command   the command
     * @param arguments what follows the command's word
     * @return the program and its arguments
     * @throws NodeException if the host or an argument is not of the form it must have
     */
    public List<String> commandLine(Machine machine, NodeCommand command, String... arguments) throws NodeException {
        List<String> words = new ArrayList<>();
        words.add(command.word());
        words.addAll(List.of(arguments));
        if (arguments.length != command.arguments()) {
            throw new NodeException(NodeException.Kind.REFUSED, "Refused: " + command.word() + " takes "
                    + command.arguments() + " argument(s), not " + arguments.length + ".");
        }
        for (String word : words) {
            if (word == null || !ARGUMENT.matcher(word).matches()) {
                throw new NodeException(NodeException.Kind.REFUSED, "Refused: \"" + word
                        + "\" is not an argument the node's command may be given. Nothing was run.");
            }
        }
        if (machine.local()) {
            List<String> line = new ArrayList<>();
            line.add(access.nodeCommand().toString());
            line.addAll(words);
            return List.copyOf(line);
        }
        StringBuilder remote = new StringBuilder("\"$HOME/").append(NodeHome.COMMAND).append('"');
        for (String word : words) {
            remote.append(" '").append(word).append('\'');
        }
        return overSsh(machine, remote.toString());
    }

    /**
     * The program and arguments that install the node on a machine.
     *
     * @param machine the machine
     * @return the program and its arguments
     * @throws NodeException if the host or the script's path is not of the form it must have
     */
    public List<String> installLine(Machine machine) throws NodeException {
        if (machine.local()) {
            return List.of(SHELL, access.installScript().toString());
        }
        if (!HOME_PATH.matcher(access.remoteInstallScript()).matches() || access.remoteInstallScript().contains("..")) {
            throw new NodeException(NodeException.Kind.REFUSED, "Refused: \"" + access.remoteInstallScript()
                    + "\" is not a path the install script may have. Nothing was run.");
        }
        return overSsh(machine, SHELL + " \"$HOME/" + access.remoteInstallScript() + "\"");
    }

    private List<String> overSsh(Machine machine, String remoteCommand) throws NodeException {
        if (!HOST.matcher(machine.host()).matches()) {
            throw new NodeException(NodeException.Kind.REFUSED, "Refused: \"" + machine.host()
                    + "\" is not a host name ssh may be given. Nothing was run.");
        }
        return List.of(access.ssh().toString(), "-i", access.fleetKey().toString(),
                "-o", "BatchMode=yes", "-o", "IdentitiesOnly=yes", "-o", "IdentityAgent=none",
                "-o", "ConnectTimeout=5", "--", machine.host(), remoteCommand);
    }

    /**
     * Runs one command of a machine's node and waits for it.
     *
     * @param machine   the machine
     * @param command   the command
     * @param arguments what follows the command's word
     * @return what the command printed to standard output
     * @throws NodeException if the command was refused, the machine is unreachable, it has no node,
     *                       or the command failed or ran past its time limit
     */
    public String run(Machine machine, NodeCommand command, String... arguments) throws NodeException {
        List<String> line = commandLine(machine, command, arguments);
        String what = "\"" + command.word() + "\"";
        if (machine.local() && !Files.isRegularFile(access.nodeCommand())) {
            throw notInstalled(machine);
        }
        ProcessResult result = ProcessRunner.run(line, access.commandTimeout(), null);
        if (result.succeeded()) {
            return result.output();
        }
        if (result.started() && !result.timedOut() && !machine.local() && result.exitCode() != 255
                && (result.exitCode() == 127 || result.errors().contains("No such file"))) {
            throw notInstalled(machine);
        }
        throw failure(machine, "The node's command " + what, access.commandTimeout(), result);
    }

    private static NodeException notInstalled(Machine machine) {
        return new NodeException(NodeException.Kind.NOT_INSTALLED, "No node is installed on " + machine.host() + ".");
    }

    private NodeException failure(Machine machine, String what, Duration timeout, ProcessResult result) {
        String where = " on " + machine.host();
        if (!result.started()) {
            return new NodeException(NodeException.Kind.FAILED,
                    what + where + " could not be started: " + result.errors().strip());
        }
        String errors = result.lastErrorLines();
        String tail = errors.isEmpty() ? "" : "\n" + errors;
        if (result.timedOut()) {
            return new NodeException(NodeException.Kind.TIMED_OUT, what + where + " did not finish within "
                    + seconds(timeout) + " and was stopped." + tail);
        }
        if (!machine.local() && result.exitCode() == 255) {
            return new NodeException(NodeException.Kind.UNREACHABLE,
                    machine.host() + " could not be reached over ssh." + tail);
        }
        return new NodeException(NodeException.Kind.FAILED,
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
     * Reads the state of a machine's node. A machine that cannot be reached, has no node, or whose
     * node does not answer is a reading, not an exception.
     *
     * @param machine the machine
     * @return what was found
     */
    public MachineReading read(Machine machine) {
        try {
            NodeStatus status = NodeStatus.parse(run(machine, NodeCommand.STATUS));
            return new MachineReading(machine, status.state(), status, null);
        } catch (NodeException e) {
            NodeState state = switch (e.kind()) {
                case UNREACHABLE -> NodeState.UNREACHABLE;
                case NOT_INSTALLED -> NodeState.NOT_INSTALLED;
                case REFUSED, TIMED_OUT, FAILED, UNREADABLE -> NodeState.FAILED;
            };
            return new MachineReading(machine, state, null, state == NodeState.NOT_INSTALLED ? null : e.getMessage());
        }
    }

    /**
     * The node's status.
     *
     * @param machine the machine
     * @return the status
     * @throws NodeException if the node could not be asked or its answer could not be read
     */
    public NodeStatus status(Machine machine) throws NodeException {
        return NodeStatus.parse(run(machine, NodeCommand.STATUS));
    }

    /**
     * The kouriers a machine's node holds.
     *
     * @param machine the machine
     * @return the kouriers
     * @throws NodeException if the node could not be asked or its answer could not be read
     */
    public List<KourierRow> kouriers(Machine machine) throws NodeException {
        return KourierRow.parseAll(run(machine, NodeCommand.KOURIERS));
    }

    /**
     * The chain of one kourier, as the node prints it.
     *
     * @param machine the machine
     * @param kourier the kourier's UUID
     * @return the text, as is
     * @throws NodeException if the node could not be asked, or the UUID is not an argument it may be given
     */
    public String show(Machine machine, String kourier) throws NodeException {
        return run(machine, NodeCommand.SHOW, kourier);
    }

    /**
     * Creates the node's folder, keys and settings; harmless when they are there.
     *
     * @param machine the machine
     * @return what the node printed
     * @throws NodeException if the node could not be asked or refused
     */
    public String init(Machine machine) throws NodeException {
        return run(machine, NodeCommand.INIT).strip();
    }

    /**
     * Starts the node.
     *
     * @param machine the machine
     * @return what the node printed
     * @throws NodeException if the node could not be asked or did not start
     */
    public String start(Machine machine) throws NodeException {
        return run(machine, NodeCommand.START).strip();
    }

    /**
     * Stops the node.
     *
     * @param machine the machine
     * @return what the node printed
     * @throws NodeException if the node could not be asked or did not stop
     */
    public String stop(Machine machine) throws NodeException {
        return run(machine, NodeCommand.STOP).strip();
    }

    /**
     * Puts one invented example kourier into the node.
     *
     * @param machine the machine
     * @return the example's UUID
     * @throws NodeException if the node could not be asked or refused
     */
    public String launchExample(Machine machine) throws NodeException {
        return run(machine, NodeCommand.LAUNCH_EXAMPLE).strip();
    }

    /**
     * Puts one standard test agent into the node.
     *
     * @param machine the machine
     * @param agent   the agent's word: failsafe, approval, information, junk or critical
     * @return the UUID of the agent's kourier
     * @throws NodeException if the node could not be asked or refused
     */
    public String launchTest(Machine machine, String agent) throws NodeException {
        return run(machine, NodeCommand.LAUNCH_TEST, agent).strip();
    }

    /**
     * Builds and installs the node on a machine, from the source that machine has. It can take
     * minutes. A second install on a machine where one is under way is refused.
     *
     * @param machine the machine
     * @param lines   told each line the install prints as it arrives; null when nobody is watching
     * @return everything the install printed to standard output
     * @throws NodeException if an install is under way there, the machine is unreachable, the
     *                       script is missing, or the install failed or ran past its time limit
     */
    public String install(Machine machine, Consumer<String> lines) throws NodeException {
        List<String> line = installLine(machine);
        if (!installing.add(machine.host())) {
            throw new NodeException(NodeException.Kind.REFUSED,
                    "An install is already under way on " + machine.host() + ". Nothing was run.");
        }
        try {
            if (machine.local() && !Files.isRegularFile(access.installScript())) {
                throw new NodeException(NodeException.Kind.FAILED, "The install script is not on " + machine.host()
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
