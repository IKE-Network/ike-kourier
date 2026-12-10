package network.ike.kourier.dashboard;

import java.util.List;

/**
 * How one run of a program ended.
 *
 * @param started  whether the program could be started at all
 * @param exitCode what it exited with; -1 when it did not start or was stopped at its time limit
 * @param output   everything it wrote to standard output
 * @param errors   everything it wrote to standard error, or why it could not be started
 * @param timedOut whether it was stopped because it ran past its time limit
 */
public record ProcessResult(boolean started, int exitCode, String output, String errors, boolean timedOut) {

    /** How many of the last lines of standard error a failure message carries. */
    public static final int ERROR_LINES = 6;

    /**
     * Whether the program ran to its end and exited with zero.
     *
     * @return whether it succeeded
     */
    public boolean succeeded() {
        return started && !timedOut && exitCode == 0;
    }

    /**
     * The last lines of standard error, for a failure message.
     *
     * @return up to {@value #ERROR_LINES} lines, empty when nothing was written
     */
    public String lastErrorLines() {
        List<String> lines = errors.strip().lines().filter(line -> !line.isBlank()).toList();
        return String.join("\n", lines.subList(Math.max(0, lines.size() - ERROR_LINES), lines.size()));
    }
}
