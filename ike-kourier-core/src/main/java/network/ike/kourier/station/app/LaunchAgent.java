package network.ike.kourier.station.app;

import network.ike.kourier.KourierException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * The launchd agent that keeps a machine's station running for the person logged in: its property
 * list file, and the {@code launchctl} calls that load and unload it.
 *
 * <p>The agent runs {@code kourier run}, starts it again if it ends, starts it at log-in, and
 * sends its output to the station's log file. The property list holds no credential.
 *
 * @param label      the agent's label, which is also its file's name
 * @param folder     the folder of the person's launch agents
 * @param launchctl  the {@code launchctl} executable
 * @param userNumber the number of the person's account, which names their launchd domain
 */
public record LaunchAgent(String label, Path folder, String launchctl, long userNumber) {

    /** What the label of a station's agent begins with; the station's name follows a full stop. */
    public static final String LABEL = "network.ike.kourier.station";

    /**
     * Checks the values.
     */
    public LaunchAgent {
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(folder, "folder");
        Objects.requireNonNull(launchctl, "launchctl");
    }

    /**
     * The agent of a station of the person running this process: {@code ~/Library/LaunchAgents},
     * the system's {@code launchctl}, and their account's number.
     *
     * @param station the station's name
     * @return the agent
     * @throws KourierException if the account's number cannot be found
     */
    public static LaunchAgent standard(String station) {
        Path folder = Path.of(System.getProperty("user.home"), "Library", "LaunchAgents");
        Result id = run(List.of("/usr/bin/id", "-u"));
        if (id.exit() != 0) {
            throw new KourierException("The account's number could not be found: " + id.output());
        }
        return new LaunchAgent(LABEL + "." + station, folder, "/bin/launchctl", Long.parseLong(id.output().strip()));
    }

    /**
     * The agent's property list file.
     *
     * @return the file named by the label in the launch agents folder
     */
    public Path file() {
        return folder.resolve(label + ".plist");
    }

    /**
     * Whether the agent's property list file exists.
     *
     * @return true after {@link #start(KourierRoot, StationHome)}
     */
    public boolean installed() {
        return Files.isRegularFile(file());
    }

    /**
     * The property list of the agent for a station.
     *
     * @param root the machine's kourier folder, whose command the agent runs
     * @param home the station's home
     * @return the file's text
     */
    public String propertyList(KourierRoot root, StationHome home) {
        String log = escape(home.log().toString());
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
                <plist version="1.0">
                <dict>
                    <key>Label</key>
                    <string>%s</string>
                    <key>ProgramArguments</key>
                    <array>
                        <string>%s</string>
                        <string>--station</string>
                        <string>%s</string>
                        <string>run</string>
                    </array>
                    <key>EnvironmentVariables</key>
                    <dict>
                        <key>%s</key>
                        <string>%s</string>
                    </dict>
                    <key>RunAtLoad</key>
                    <true/>
                    <key>KeepAlive</key>
                    <true/>
                    <key>ThrottleInterval</key>
                    <integer>30</integer>
                    <key>ProcessType</key>
                    <string>Background</string>
                    <key>StandardOutPath</key>
                    <string>%s</string>
                    <key>StandardErrorPath</key>
                    <string>%s</string>
                </dict>
                </plist>
                """.formatted(escape(label), escape(root.command().toString()), escape(home.name()),
                KourierRoot.VARIABLE, escape(root.folder().toString()), log, log);
    }

    /**
     * Writes the property list and loads the agent, which starts the station. An agent that is
     * loaded is unloaded first, so a start after a new installation runs the new software.
     *
     * @param root the machine's kourier folder
     * @param home the station's home
     * @throws KourierException if the file cannot be written or launchd refuses the agent
     */
    public void start(KourierRoot root, StationHome home) {
        try {
            Files.createDirectories(folder);
            Files.createDirectories(home.log().getParent());
            Files.writeString(file(), propertyList(root, home), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new KourierException("The agent's file cannot be written: " + file(), e);
        }
        if (loaded()) {
            unload();
        }
        Result result = run(List.of(launchctl, "bootstrap", "gui/" + userNumber, file().toString()));
        if (result.exit() != 0) {
            throw new KourierException("launchd did not start the station: " + result.output().strip());
        }
    }

    /**
     * Unloads the agent, which stops the station, and removes the property list so the station does
     * not start at the next log-in.
     *
     * @return true if a loaded agent was unloaded; false if none was loaded
     * @throws KourierException if launchd refuses
     */
    public boolean stop() {
        boolean was = loaded();
        if (was) {
            unload();
        }
        try {
            Files.deleteIfExists(file());
        } catch (IOException e) {
            throw new KourierException("The agent's file cannot be removed: " + file(), e);
        }
        return was;
    }

    /**
     * Whether launchd has the agent loaded.
     *
     * @return true while the agent is loaded
     */
    public boolean loaded() {
        return run(List.of(launchctl, "print", "gui/" + userNumber + "/" + label)).exit() == 0;
    }

    private void unload() {
        Result result = run(List.of(launchctl, "bootout", "gui/" + userNumber + "/" + label));
        if (result.exit() != 0) {
            throw new KourierException("launchd did not stop the station: " + result.output().strip());
        }
        // launchd unloads after the process has ended; a start that follows at once would be refused.
        for (int i = 0; i < 100 && loaded(); i++) {
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** What a process answered. */
    private record Result(int exit, String output) {
    }

    private static Result run(List<String> command) {
        try {
            Process process = new ProcessBuilder(new ArrayList<>(command)).redirectErrorStream(true)
                    .redirectInput(ProcessBuilder.Redirect.from(new java.io.File("/dev/null"))).start();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return new Result(-1, "No answer in 30 seconds: " + String.join(" ", command));
            }
            return new Result(process.exitValue(), output);
        } catch (IOException e) {
            return new Result(-1, e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result(-1, "Interrupted.");
        }
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
