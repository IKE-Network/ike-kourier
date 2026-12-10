package network.ike.kourier.dashboard;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Runs a program from a list of arguments, never through a shell: nothing on its standard input,
 * its standard output and standard error kept apart, and a time limit after which it and whatever
 * it started are stopped.
 */
public final class ProcessRunner {

    private static final File NOTHING = new File("/dev/null");

    private ProcessRunner() {
    }

    /**
     * Runs a program and waits for it, no longer than the time limit.
     *
     * @param arguments the program and its arguments
     * @param timeout   how long it may run
     * @param lines     told each line of standard output and standard error as it arrives, on
     *                  threads of this runner; null when nobody is watching
     * @return how the run ended; a program that cannot be started is a result, not an exception
     */
    public static ProcessResult run(List<String> arguments, Duration timeout, Consumer<String> lines) {
        ProcessBuilder builder = new ProcessBuilder(arguments);
        builder.redirectInput(ProcessBuilder.Redirect.from(NOTHING));
        Process process;
        try {
            process = builder.start();
        } catch (IOException e) {
            return new ProcessResult(false, -1, "", e.getMessage() == null ? e.toString() : e.getMessage(), false);
        }
        StringBuffer output = new StringBuffer();
        StringBuffer errors = new StringBuffer();
        Thread outputReader = Thread.ofVirtual().start(() -> read(process.getInputStream(), output, lines));
        Thread errorReader = Thread.ofVirtual().start(() -> read(process.getErrorStream(), errors, lines));
        boolean ended;
        boolean interrupted = false;
        try {
            ended = process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            ended = false;
            interrupted = true;
        }
        if (!ended) {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
        }
        try {
            if (!ended) {
                process.waitFor(5, TimeUnit.SECONDS);
            }
            // A program that left something running may keep its output open: do not wait on that.
            Duration patience = Duration.ofSeconds(ended ? 5 : 1);
            outputReader.join(patience);
            errorReader.join(patience);
        } catch (InterruptedException e) {
            interrupted = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
        if (!ended) {
            return new ProcessResult(true, -1, output.toString(), errors.toString(), true);
        }
        return new ProcessResult(true, process.exitValue(), output.toString(), errors.toString(), false);
    }

    private static void read(InputStream stream, StringBuffer into, Consumer<String> lines) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                into.append(line).append('\n');
                if (lines != null) {
                    lines.accept(line);
                }
            }
        } catch (IOException e) {
            // The program was stopped, or closed its output: what was read stands.
        }
    }
}
