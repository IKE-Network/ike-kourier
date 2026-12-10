package network.ike.kourier.dashboard;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;

/**
 * The stand-ins the tests run in place of the real programs, all shell scripts inside one
 * temporary folder: an {@code ssh} that records its arguments and then runs its last argument as a
 * shell command with {@code HOME} set to a folder of its own for the host, so no host is ever
 * reached; a node command that answers from files beside it; and an install script. Nothing of
 * the real {@code ~/.ike}, {@code ~/.ssh} or {@code ~/Library} is named or touched.
 */
final class StandIns {

    /** A kourier of the stand-in node. */
    static final String KOURIER = "0b6f4c1e-58a1-4d0c-9a51-3f1f0e7c2a11";

    static final String RUNNING = """
            {"machine":"Komet-MacBook-0FB8","version":"1-SNAPSHOT","home":"/Users/x/.ike/kourier",
             "initialised":true,"agentInstalled":true,"running":true,"pid":4711,
             "startedAt":"2026-12-10T18:00:00Z","lastPassAt":"2026-12-10T18:05:10Z",
             "lastPassFailures":["mail station: mailbox not reachable"],
             "kouriers":3,"outstanding":1,"atRest":2,"setAside":0,"deadLetters":0,
             "stations":[{"station":"7c9e6679-7425-40de-944b-e07fc1f90ae7","name":"Kernel","kind":"Kernel station"}],
             "somethingNew":{"deep":[1,2,3]}}
            """;

    static final String STOPPED = """
            {"machine":"Komet-MacBook-0FB8","version":"1-SNAPSHOT","home":"/Users/x/.ike/kourier",
             "initialised":true,"agentInstalled":true,"running":false,"pid":null,"startedAt":null,
             "lastPassAt":null,"lastPassFailures":[],"kouriers":3,"outstanding":1,"atRest":2,
             "setAside":0,"deadLetters":0,"stations":[]}
            """;

    static final String NOT_INITIALISED = """
            {"version":"1-SNAPSHOT","initialised":false}
            """;

    static final String KOURIERS = """
            [{"kourier":"0b6f4c1e-58a1-4d0c-9a51-3f1f0e7c2a11","subject":"Draft agenda for Thursday",
              "sender":"Dana Example <dana@example.org>","state":"WAITING_FOR_CURATOR","disposition":null,
              "commits":5,"hopBudget":16,"rounds":1,"heads":1,"lastChange":"2026-12-10T18:05:10Z"},
             {"kourier":"5d1e7f0a-2b3c-4d5e-8f90-a1b2c3d4e5f6","subject":"Invoice 12","sender":"Lee <lee@example.org>",
              "state":"SETTLED","disposition":"Reply needed","commits":7,"hopBudget":16,"rounds":2,"heads":1,
              "lastChange":"2026-12-09T08:00:00Z","unknownField":true}]
            """;

    private static final String NODE = """
            #!/bin/sh
            here=$(dirname "$0")
            printf '%s\\n' "$*" >> "$here/node.log"
            if [ -f "$here/hang" ]; then
              exec sleep 30
            fi
            if [ -f "$here/fail-$1" ]; then
              echo "noise before the failure" >&2
              echo "stand-in node: $1 refused" >&2
              exit 3
            fi
            case "$1" in
              status) cat "$here/status.json" ;;
              kouriers) cat "$here/kouriers.json" ;;
              show) cat "$here/chain-$2.txt" ;;
              init|start|stop)
                if [ -f "$here/after-$1.json" ]; then
                  cp "$here/after-$1.json" "$here/status.json"
                fi
                echo "stand-in node: $1 done"
                ;;
              launch-example) echo "11111111-2222-3333-4444-555555555555" ;;
              launch-test) echo "22222222-2222-3333-4444-555555555555" ;;
              *) echo "stand-in node: unknown command $1" >&2; exit 64 ;;
            esac
            """;

    private static final String SSH = """
            #!/bin/sh
            here=$(dirname "$0")
            echo "CALL" >> "$here/ssh.log"
            for argument in "$@"; do
              printf '%s\\n' "$argument" >> "$here/ssh.log"
              host=$command
              command=$argument
            done
            if [ -f "$here/hang-$host" ]; then
              exec sleep 30
            fi
            if [ -f "$here/unreachable-$host" ]; then
              echo "ssh: connect to host $host port 22: Operation timed out" >&2
              exit 255
            fi
            HOME="$here/../homes/$host"
            export HOME
            exec /bin/sh -c "$command"
            """;

    private final Path root;
    private final Path bin;

    /**
     * Writes the stand-in ssh into a temporary folder.
     *
     * @param root the test's temporary folder
     */
    StandIns(Path root) {
        this.root = root;
        try {
            this.bin = Files.createDirectories(root.resolve("bin"));
            script(bin.resolve("ssh"), SSH);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** How the client reaches the stand-ins, with the given time limit for a command. */
    NodeAccess access(Duration commandTimeout) {
        return new NodeAccess(bin.resolve("ssh"), root.resolve("keys").resolve("id_ed25519_fleet"),
                nodeFolder(new Machine("this-mac", true)).resolve("kourier"),
                root.resolve("local-source").resolve("install-node.sh"), NodeAccess.INSTALL_SCRIPT,
                commandTimeout, Duration.ofSeconds(20));
    }

    NodeAccess access() {
        return access(Duration.ofSeconds(10));
    }

    /** The folder the node command of a machine is in, whether or not a node is installed there. */
    Path nodeFolder(Machine machine) {
        return machine.local()
                ? root.resolve("local-home").resolve(NodeHome.FOLDER).resolve("bin")
                : root.resolve("homes").resolve(machine.host()).resolve(NodeHome.FOLDER).resolve("bin");
    }

    /** Installs a stand-in node on a machine, answering the given status and the standard kouriers. */
    void node(Machine machine, String status) {
        try {
            Path folder = Files.createDirectories(nodeFolder(machine));
            script(folder.resolve("kourier"), NODE);
            Files.writeString(folder.resolve("status.json"), status);
            Files.writeString(folder.resolve("kouriers.json"), KOURIERS);
            Files.writeString(folder.resolve("chain-" + KOURIER + ".txt"), "commit 1\ncommit 2\n");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Writes a file beside a machine's node command: an answer, or a marker such as {@code hang}. */
    void beside(Machine machine, String name, String content) {
        try {
            Files.createDirectories(nodeFolder(machine));
            Files.writeString(nodeFolder(machine).resolve(name), content);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    void removeBeside(Machine machine, String name) {
        try {
            Files.deleteIfExists(nodeFolder(machine).resolve(name));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Makes the stand-in ssh fail to reach a host, as ssh does: exit 255. */
    void unreachable(String host, boolean unreachable) {
        marker(bin.resolve("unreachable-" + host), unreachable);
    }

    /** Makes the stand-in ssh hang for a host. */
    void hanging(String host, boolean hanging) {
        marker(bin.resolve("hang-" + host), hanging);
    }

    private static void marker(Path file, boolean there) {
        try {
            if (there) {
                Files.writeString(file, "");
            } else {
                Files.deleteIfExists(file);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Writes a machine's install script: it prints three lines, then installs a stand-in node that
     * answers "not initialised", or fails when asked to.
     */
    void installScript(Machine machine, boolean fails) {
        Path script = machine.local()
                ? access().installScript()
                : root.resolve("homes").resolve(machine.host()).resolve(NodeAccess.INSTALL_SCRIPT);
        Path prepared = root.resolve("prepared-" + machine.host());
        Path folder = nodeFolder(machine);
        try {
            Files.createDirectories(script.getParent());
            Files.createDirectories(prepared);
            script(prepared.resolve("kourier"), NODE);
            Files.writeString(prepared.resolve("status.json"), NOT_INITIALISED);
            Files.writeString(prepared.resolve("after-init.json"), STOPPED);
            Files.writeString(prepared.resolve("after-start.json"), RUNNING);
            Files.writeString(prepared.resolve("after-stop.json"), STOPPED);
            Files.writeString(prepared.resolve("kouriers.json"), "[]");
            String body = "#!/bin/sh\n"
                    + "echo \"$0\" >> '" + root.resolve("install.log") + "'\n"
                    + "echo 'Building the node'\n"
                    + "echo 'a warning from the build' >&2\n"
                    + (fails
                    ? "echo 'stand-in install: the build failed' >&2\nexit 1\n"
                    : "mkdir -p '" + folder + "'\ncp -p '" + prepared + "'/* '" + folder + "'/\n"
                    + "echo 'Installed the node'\n");
            // Not executable: the dashboard runs it with /bin/sh.
            Files.writeString(script, body);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The lines of a log file a stand-in wrote; empty when it was never run. */
    List<String> log(Path file) {
        try {
            return Files.exists(file) ? Files.readAllLines(file, StandardCharsets.UTF_8) : List.of();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Every argument the stand-in ssh was given, each call after a line of {@code CALL}. */
    List<String> sshLog() {
        return log(bin.resolve("ssh.log"));
    }

    /** The command lines a machine's stand-in node was given. */
    List<String> nodeLog(Machine machine) {
        return log(nodeFolder(machine).resolve("node.log"));
    }

    /** The install scripts that were run, by their paths. */
    List<String> installLog() {
        return log(root.resolve("install.log"));
    }

    private static void script(Path path, String content) throws IOException {
        Files.writeString(path, content);
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rwxr-xr-x"));
    }
}
