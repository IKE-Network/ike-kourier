package network.ike.kourier.dashboard;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.List;
import java.util.function.Supplier;

/**
 * The name of the machine the dashboard runs on: what {@code scutil --get LocalHostName} answers,
 * and when that cannot be asked, what Java knows the host as.
 */
public final class LocalHostName implements Supplier<String> {

    private static final String SCUTIL = "/usr/sbin/scutil";

    /** Creates the lookup. */
    public LocalHostName() {
    }

    /**
     * Asks the machine for its name.
     *
     * @return the local host name, never blank
     */
    @Override
    public String get() {
        ProcessResult asked = ProcessRunner.run(List.of(SCUTIL, "--get", "LocalHostName"), Duration.ofSeconds(5), null);
        if (asked.succeeded() && !asked.output().isBlank()) {
            return asked.output().strip();
        }
        try {
            String name = InetAddress.getLocalHost().getHostName();
            if (name != null && !name.isBlank()) {
                return name;
            }
        } catch (UnknownHostException e) {
            // Falls through to the name of last resort.
        }
        return "localhost";
    }
}
