package network.ike.kourier.dashboard;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * The stand-ins the tests run in place of the real programs, all shell scripts inside one
 * temporary folder: an {@code ssh} that records its arguments and then runs its last argument as a
 * shell command with {@code HOME} set to a folder of its own for the host, passing its standard
 * input on, so no host is ever reached; a node command that keeps a small state for each node in
 * files beside it (the roles it was created with, whether it is running, and exactly what
 * {@code apply-fleet} last read from its standard input); and an install script. Nothing of the
 * real {@code ~/.ike}, {@code ~/.ssh} or {@code ~/Library} is named or touched.
 */
final class StandIns {

    /** A kourier of every stand-in node. */
    static final String KOURIER = "0b6f4c1e-58a1-4d0c-9a51-3f1f0e7c2a11";

    /** What a stand-in node answers to {@code launch-test}. */
    static final String LAUNCHED = "22222222-2222-3333-4444-555555555555";

    static final String RUNNING = """
            {"machine":"Komet-MacBook-0FB8","node":"test-2","version":"1-SNAPSHOT",
             "home":"/Users/x/.ike/kourier/nodes/test-2",
             "initialised":true,"agentInstalled":true,"running":true,"pid":4711,
             "startedAt":"2026-12-10T18:00:00Z","lastPassAt":"2026-12-10T18:05:10Z",
             "lastPassFailures":["mail station: mailbox not reachable"],
             "kouriers":3,"outstanding":1,"atRest":2,"setAside":0,"deadLetters":0,"inFleet":true,
             "stations":[{"station":"7c9e6679-7425-40de-944b-e07fc1f90ae7","name":"Kernel","kind":"Kernel station"}],
             "somethingNew":{"deep":[1,2,3]}}
            """;

    static final String STOPPED = """
            {"machine":"Komet-MacBook-0FB8","node":"test-1","version":"1-SNAPSHOT",
             "home":"/Users/x/.ike/kourier/nodes/test-1",
             "initialised":true,"agentInstalled":true,"running":false,"pid":null,"startedAt":null,
             "lastPassAt":null,"lastPassFailures":[],"kouriers":3,"outstanding":1,"atRest":2,
             "setAside":0,"deadLetters":0,"inFleet":false,
             "stations":[{"station":"1c9e6679-7425-40de-944b-e07fc1f90ae7","name":"Mail adapter","kind":"Mail adapter station"},
                         {"station":"2c9e6679-7425-40de-944b-e07fc1f90ae7","name":"Scoring","kind":"Scoring station"}]}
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
            if [ "$1" = "--node" ]; then
              node=$2
              command=$3
              shift 3
            else
              node=""
              command=$1
              shift
            fi
            if [ -f "$here/fail-$command" ] || [ -f "$here/fail-$node-$command" ]; then
              echo "noise before the failure" >&2
              echo "stand-in node: $command refused" >&2
              exit 3
            fi
            machine=$(cat "$here/machine" 2>/dev/null || echo stand-in)
            folder="$here/nodes/$node"
            label() {
              case "$1" in
                mail-adapter) echo "Mail adapter" ;;
                scoring) echo "Scoring" ;;
                kernel) echo "Kernel" ;;
                curator) echo "Curator" ;;
                *) echo "$1" ;;
              esac
            }
            status_of() {
              d="$here/nodes/$1"
              if [ -f "$d/status.json" ]; then
                cat "$d/status.json"
                return
              fi
              stations=""
              for role in $(cat "$d/roles"); do
                name=$(label "$role")
                one=$(printf '{"station":"%s-%s","name":"%s","kind":"%s station"}' "$1" "$role" "$name" "$name")
                stations="$stations${stations:+,}$one"
              done
              if [ -f "$d/running" ]; then
                run='"running":true,"pid":4711,"startedAt":"2026-12-10T18:00:00Z","lastPassAt":"2026-12-10T18:05:10Z","lastPassFailures":[]'
              else
                run='"running":false,"pid":null,"startedAt":null,"lastPassAt":null,"lastPassFailures":[]'
              fi
              if [ -f "$d/fleet-in.json" ]; then fleet=true; else fleet=false; fi
              printf '{"machine":"%s","node":"%s","version":"1-SNAPSHOT","home":"/Users/x/.ike/kourier/nodes/%s","initialised":true,"agentInstalled":true,%s,"kouriers":3,"outstanding":1,"atRest":2,"setAside":0,"deadLetters":0,"inFleet":%s,"stations":[%s]}' \\
                "$machine" "$1" "$1" "$run" "$fleet" "$stations"
            }
            if [ -z "$node" ]; then
              case "$command" in
                nodes)
                  if [ -f "$here/nodes.json" ]; then
                    cat "$here/nodes.json"
                    exit 0
                  fi
                  printf '['
                  separator=""
                  for d in "$here"/nodes/*/; do
                    [ -d "$d" ] || continue
                    printf '%s' "$separator"
                    status_of "$(basename "$d")"
                    separator=","
                  done
                  printf ']\\n'
                  ;;
                *) echo "stand-in node: unknown command $command" >&2; exit 64 ;;
              esac
              exit 0
            fi
            case "$command" in
              create)
                if [ ! -d "$folder" ]; then
                  if [ $# -eq 0 ]; then
                    echo "stand-in node: create needs a role" >&2
                    exit 64
                  fi
                  mkdir -p "$folder"
                  printf '%s\\n' "$@" > "$folder/roles"
                fi
                echo "Node $node of $machine has the stations $(echo $(cat "$folder/roles"))."
                exit 0
                ;;
              status)
                if [ -d "$folder" ]; then
                  status_of "$node"
                  echo
                else
                  printf '{"machine":"%s","node":"%s","version":"1-SNAPSHOT","initialised":false}\\n' "$machine" "$node"
                fi
                exit 0
                ;;
              kouriers)
                if [ -f "$folder/kouriers.json" ]; then
                  cat "$folder/kouriers.json"
                elif [ -d "$folder" ] && [ -f "$here/kouriers.json" ]; then
                  cat "$here/kouriers.json"
                else
                  echo "[]"
                fi
                exit 0
                ;;
            esac
            if [ ! -d "$folder" ]; then
              echo "This machine has no node called $node." >&2
              exit 1
            fi
            case "$command" in
              show) cat "$here/chain-$1.txt" ;;
              card)
                stations=""
                for role in $(cat "$folder/roles"); do
                  one=$(printf '{"role":"%s","station":"%s-%s","keys":[]}' "$role" "$node" "$role")
                  stations="$stations${stations:+,}$one"
                done
                printf '{"host":"","machine":"%s","node":"%s","deliveryFolder":"/stand-in/%s/%s/deliveries","stations":[%s]}\\n' \\
                  "$machine" "$node" "$machine" "$node" "$stations"
                ;;
              apply-fleet)
                cat > "$folder/fleet-in.json"
                echo "Node $node has the configuration of a fleet."
                ;;
              start)
                : > "$folder/running"
                echo "Node $node is started."
                ;;
              stop)
                rm -f "$folder/running"
                echo "Node $node is stopped."
                ;;
              launch-test)
                if grep -qx mail-adapter "$folder/roles"; then
                  echo "22222222-2222-3333-4444-555555555555"
                else
                  echo "Node $node has no mail adapter station, so it cannot launch a test agent." >&2
                  exit 1
                fi
                ;;
              remove)
                if [ -f "$folder/running" ]; then
                  echo "Node $node is running. Stop it before removing it." >&2
                  exit 1
                fi
                rm -rf "$folder"
                echo "Node $node is removed, with its keys and its kouriers."
                ;;
              *) echo "stand-in node: unknown command $command" >&2; exit 64 ;;
            esac
            """;

    private static final String SSH = """
            #!/bin/sh
            here=$(dirname "$0")
            {
              echo "CALL"
              for argument in "$@"; do
                printf '%s\\n' "$argument"
              done
            } >> "$here/ssh.log"
            for argument in "$@"; do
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

    /** The file a test keeps the fleet's nodes in; never the real one. */
    Path membersFile() {
        return root.resolve("dashboard").resolve("fleet-members.json");
    }

    /** The folder the node command of a machine is in, whether or not the software is installed there. */
    Path nodeFolder(Machine machine) {
        return machine.local()
                ? root.resolve("local-home").resolve(NodeHome.FOLDER).resolve("bin")
                : root.resolve("homes").resolve(machine.host()).resolve(NodeHome.FOLDER).resolve("bin");
    }

    /** Installs the stand-in node software on a machine, with no node; harmless when it is there. */
    void software(Machine machine) {
        try {
            Path folder = Files.createDirectories(nodeFolder(machine));
            if (Files.exists(folder.resolve("kourier"))) {
                return;
            }
            prepare(folder, machine);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void prepare(Path folder, Machine machine) throws IOException {
        script(folder.resolve("kourier"), NODE);
        Files.writeString(folder.resolve("machine"), Machine.plainName(machine.host()) + "\n");
        Files.writeString(folder.resolve("kouriers.json"), KOURIERS);
        Files.writeString(folder.resolve("chain-" + KOURIER + ".txt"), "commit 1\ncommit 2\n");
    }

    /** Puts a node on a machine, installing the stand-in software there when it is missing. */
    void node(Machine machine, String name, boolean running, NodeRole... roles) {
        software(machine);
        try {
            Path folder = Files.createDirectories(nodeState(machine, name));
            List<String> words = new ArrayList<>();
            for (NodeRole role : roles) {
                words.add(role.word());
            }
            Files.writeString(folder.resolve("roles"), String.join("\n", words) + "\n");
            marker(folder.resolve("running"), running);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The folder a stand-in node keeps its state in. */
    Path nodeState(Machine machine, String name) {
        return nodeFolder(machine).resolve("nodes").resolve(name);
    }

    /** Whether a machine has a node of a name. */
    boolean exists(Machine machine, String name) {
        return Files.isDirectory(nodeState(machine, name));
    }

    /** Whether a stand-in node is running. */
    boolean running(Machine machine, String name) {
        return Files.exists(nodeState(machine, name).resolve("running"));
    }

    /** The roles a stand-in node was created with. */
    List<String> roles(Machine machine, String name) {
        return log(nodeState(machine, name).resolve("roles"));
    }

    /** Exactly what a node's {@code apply-fleet} last read from its standard input; null when it never ran. */
    String received(Machine machine, String name) {
        Path file = nodeState(machine, name).resolve("fleet-in.json");
        try {
            return Files.exists(file) ? Files.readString(file, StandardCharsets.UTF_8) : null;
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
     * Writes a machine's install script: it prints three lines, then installs the stand-in node
     * software with no node, or fails when asked to.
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
            prepare(prepared, machine);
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
