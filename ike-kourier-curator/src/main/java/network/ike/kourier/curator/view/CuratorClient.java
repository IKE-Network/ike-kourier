package network.ike.kourier.curator.view;

import network.ike.kourier.plugin.StationAddress;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Runs the curator's verbs of a station's command: directly on this machine, and over ssh with the
 * fleet key on another, never through an SSH agent. A word of a command is a name, a UUID or a
 * disposition's key; a person's reason goes on standard input, so nothing a person types reaches a
 * shell.
 */
public final class CuratorClient {

    /** Where the station software keeps its command, under the user's home on every machine. */
    public static final String COMMAND = ".ike/kourier/bin/kourier";

    private static final Pattern WORD = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*");

    /** What one run of the command answered. */
    public record Answer(int exit, String out, String err) {
    }

    /** Runs one command line, with its standard input, and gives its answer. */
    @FunctionalInterface
    public interface Runner {

        /**
         * Runs a command.
         *
         * @param line  the program and its arguments
         * @param input its standard input
         * @return its answer
         * @throws IOException if it could not be run or did not finish in time
         */
        Answer run(List<String> line, String input) throws IOException;
    }

    private final Path home;
    private final Runner runner;

    /**
     * Creates the client.
     *
     * @param home   the user's home folder: the command and the fleet key are found under it
     * @param runner what runs a command line
     */
    public CuratorClient(Path home, Runner runner) {
        this.home = Objects.requireNonNull(home, "home");
        this.runner = Objects.requireNonNull(runner, "runner");
    }

    /**
     * The real thing: this user's home, and processes that may run for a minute.
     *
     * @return the client
     */
    public static CuratorClient standard() {
        return new CuratorClient(Path.of(System.getProperty("user.home")), processes(Duration.ofMinutes(1)));
    }

    /**
     * The kouriers waiting at a station's curator, as the station's command gives them.
     *
     * @param station the station
     * @return the desk
     * @throws CuratorException if the command could not be run or refused
     */
    public Desk waiting(StationAddress station) throws CuratorException {
        return Desk.parse(answer(station, List.of("curator-waiting"), ""));
    }

    /**
     * Records a decision at a station.
     *
     * @param station  the station
     * @param kourier  the kourier's UUID
     * @param decision the decision's words, such as {@code accept <recommendation>}
     * @param reason   the person's reason, for {@code ask-again}; empty otherwise
     * @return what the station's command said
     * @throws CuratorException if the command could not be run or refused
     */
    public String decide(StationAddress station, String kourier, List<String> decision, String reason)
            throws CuratorException {
        List<String> words = new ArrayList<>(List.of("curator-decide", kourier));
        words.addAll(decision);
        return answer(station, words, reason == null ? "" : reason).strip();
    }

    /**
     * Asks a station for the pictures of a waiting message.
     *
     * @param station the station
     * @param kourier the kourier's UUID
     * @param load    whether the station is to ask the servers for the message's pictures now
     * @return the station's answer, as JSON
     * @throws CuratorException if the station cannot be asked or refuses
     */
    public String pictures(StationAddress station, String kourier, boolean load) throws CuratorException {
        List<String> words = new ArrayList<>(List.of("curator-pictures", kourier));
        if (load) {
            words.add("load");
        }
        return answer(station, words, "");
    }

    /**
     * Names a sender as safe at a station: the station then loads the pictures of that sender's
     * messages when they arrive.
     *
     * @param station the station
     * @param address the sender's mail address
     * @return what the station said
     * @throws CuratorException if the station cannot be asked or refuses
     */
    public String safeSender(StationAddress station, String address) throws CuratorException {
        // The address goes by standard input: it is not a word the command line is given.
        return answer(station, List.of("safe-senders", "add"), address + "\n").strip();
    }

    /**
     * The command line that runs one command of a station.
     *
     * @param station the station
     * @param words   the command's words after the station's name
     * @return the program and its arguments
     * @throws IllegalArgumentException if a word is not a name, a UUID or a key
     */
    public List<String> commandLine(StationAddress station, List<String> words) {
        List<String> all = new ArrayList<>(List.of("--station", station.station()));
        all.addAll(words);
        for (String word : all) {
            if (!WORD.matcher(word).matches() && !word.equals("--station")) {
                throw new IllegalArgumentException("\"" + word + "\" is not a word the station's command is given.");
            }
        }
        if (station.local()) {
            List<String> line = new ArrayList<>();
            line.add(home.resolve(COMMAND).toString());
            line.addAll(all);
            return List.copyOf(line);
        }
        StringBuilder remote = new StringBuilder("\"$HOME/").append(COMMAND).append('"');
        for (String word : all) {
            remote.append(" '").append(word).append('\'');
        }
        return List.of("/usr/bin/ssh", "-i", home.resolve(".ssh").resolve("id_ed25519_fleet").toString(),
                "-o", "BatchMode=yes", "-o", "IdentitiesOnly=yes", "-o", "IdentityAgent=none",
                "-o", "ConnectTimeout=10", "--", station.host(), remote.toString());
    }

    private String answer(StationAddress station, List<String> words, String input) throws CuratorException {
        Answer answer;
        try {
            answer = runner.run(commandLine(station, words), input);
        } catch (IOException e) {
            throw new CuratorException(station.label() + ": " + e.getMessage());
        }
        if (answer.exit() == 0) {
            return answer.out();
        }
        String said = answer.err().strip();
        if (!station.local() && answer.exit() == 255) {
            throw new CuratorException(station.host() + " could not be reached over ssh."
                    + (said.isEmpty() ? "" : "\n" + said));
        }
        throw new CuratorException(said.isEmpty() ? station.label() + " answered with exit code " + answer.exit() + "."
                : said);
    }

    /**
     * A runner of real processes.
     *
     * @param timeout how long a command may run before it is stopped
     * @return the runner
     */
    public static Runner processes(Duration timeout) {
        return (line, input) -> {
            Process process = new ProcessBuilder(line).start();
            CompletableFuture<String> out = read(process.getInputStream());
            CompletableFuture<String> err = read(process.getErrorStream());
            try (OutputStream stdin = process.getOutputStream()) {
                stdin.write(input.getBytes(StandardCharsets.UTF_8));
            }
            try {
                if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                    process.destroyForcibly();
                    throw new IOException("The command did not finish within " + timeout.toSeconds() + " seconds.");
                }
                return new Answer(process.exitValue(), out.get(), err.get());
            } catch (InterruptedException e) {
                process.destroyForcibly();
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted while waiting for the command.", e);
            } catch (java.util.concurrent.ExecutionException e) {
                throw new IOException("The command's output could not be read.", e.getCause());
            }
        };
    }

    private static CompletableFuture<String> read(InputStream stream) {
        return CompletableFuture.supplyAsync(() -> {
            try (InputStream in = stream) {
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                return "";
            }
        });
    }
}
