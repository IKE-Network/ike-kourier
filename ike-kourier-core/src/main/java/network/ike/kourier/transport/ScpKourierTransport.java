package network.ike.kourier.transport;

import network.ike.kourier.api.KourierTransport;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Delivers a kourier file to another host: {@code scp} copies it to its temporary name, then
 * {@code ssh ... mv} renames it to its final name. Rule D5.
 *
 * <p>The locator is {@code host:/absolute/folder} or {@code user@host:/absolute/folder}. The
 * folder must exist on the host. A locator whose folder is in or under a folder named
 * {@code ike-dev} is refused, because that folder is synced and a file is never written into it
 * over scp.
 *
 * <p>Both commands are run as argument lists, never through a local shell, and in batch mode,
 * so neither can stop to ask for a password or a host key. The remote rename is one shell
 * command on the host, with both names in single quotes.
 *
 * <p>If the copy fails, the transport asks the host to remove the temporary file, so a failed
 * copy leaves nothing. If the rename fails, the complete temporary file stays, and a later
 * delivery copies it again and renames it.
 */
public final class ScpKourierTransport implements KourierTransport {

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_][A-Za-z0-9._-]*");
    private static final String SYNCED_FOLDER = "ike-dev";

    private final String scp;
    private final String ssh;
    private final Path spool;
    private final Duration timeout;
    private final List<String> options;

    /**
     * A parsed delivery locator.
     *
     * @param host   the host, with the user when the locator names one
     * @param folder the absolute folder on the host, without a trailing slash
     */
    public record Target(String host, String folder) {

        /**
         * Parses and checks a locator.
         *
         * @param locator {@code host:/absolute/folder} or {@code user@host:/absolute/folder}
         * @return the target
         * @throws IllegalArgumentException if the locator is malformed, or names a folder in or
         *                                  under {@code ike-dev}
         */
        public static Target parse(String locator) {
            if (locator == null) {
                throw new IllegalArgumentException("An scp delivery locator is host:/absolute/folder.");
            }
            int colon = locator.indexOf(':');
            if (colon < 1) {
                throw new IllegalArgumentException("An scp delivery locator is host:/absolute/folder: " + locator);
            }
            String host = locator.substring(0, colon);
            String folder = locator.substring(colon + 1);
            int at = host.indexOf('@');
            String hostName = at < 0 ? host : host.substring(at + 1);
            if (!NAME.matcher(hostName).matches() || (at >= 0 && !NAME.matcher(host.substring(0, at)).matches())) {
                throw new IllegalArgumentException("The host of an scp delivery locator is not a host name: " + host);
            }
            if (!folder.startsWith("/")) {
                throw new IllegalArgumentException("The folder of an scp delivery locator is absolute: " + locator);
            }
            for (int i = 0; i < folder.length(); i++) {
                char c = folder.charAt(i);
                if (c == '\'' || Character.isISOControl(c)) {
                    throw new IllegalArgumentException(
                            "The folder of an scp delivery locator has no quote or control character.");
                }
            }
            for (String segment : folder.split("/")) {
                if (segment.equals(SYNCED_FOLDER)) {
                    throw new IllegalArgumentException(
                            "A kourier is never copied over scp into a folder under ike-dev: " + locator);
                }
                if (segment.equals("..")) {
                    throw new IllegalArgumentException(
                            "The folder of an scp delivery locator has no parent step: " + locator);
                }
            }
            while (folder.length() > 1 && folder.endsWith("/")) {
                folder = folder.substring(0, folder.length() - 1);
            }
            return new Target(host, folder);
        }

        /**
         * The path of a file in the folder.
         *
         * @param name the file name
         * @return the absolute path on the host
         */
        public String path(String name) {
            return folder.equals("/") ? "/" + name : folder + "/" + name;
        }
    }

    /**
     * Creates the transport.
     *
     * @param scp     the name or path of the {@code scp} executable
     * @param ssh     the name or path of the {@code ssh} executable
     * @param spool   an existing local folder for the file while it is copied, and for the
     *                commands' output; it must not be a synced folder
     * @param timeout how long one command may run before it is stopped
     */
    public ScpKourierTransport(String scp, String ssh, Path spool, Duration timeout) {
        this(scp, ssh, spool, timeout, List.of());
    }

    /**
     * Creates the transport with options given to every {@code scp} and {@code ssh} command,
     * such as the key to use. A station gives the fleet key and turns off any SSH agent, so a
     * delivery never waits for a password manager's approval.
     *
     * @param scp     the name or path of the {@code scp} executable
     * @param ssh     the name or path of the {@code ssh} executable
     * @param spool   an existing local folder for the file while it is copied, and for the
     *                commands' output; it must not be a synced folder
     * @param timeout how long one command may run before it is stopped
     * @param options the options, placed before the host in every command
     */
    public ScpKourierTransport(String scp, String ssh, Path spool, Duration timeout, List<String> options) {
        this.options = List.copyOf(Objects.requireNonNull(options, "options"));
        this.scp = Objects.requireNonNull(scp, "scp");
        this.ssh = Objects.requireNonNull(ssh, "ssh");
        this.spool = Objects.requireNonNull(spool, "spool");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("The command timeout is positive.");
        }
    }

    /**
     * Delivers a kourier file to a host: copy to the temporary name, then rename on the host.
     *
     * @param locator     {@code host:/absolute/folder} or {@code user@host:/absolute/folder}
     * @param kourier     the kourier's UUID
     * @param headHash    the commit hash of the last head in canonical order
     * @param kourierFile the bytes of the kourier file
     * @throws IOException              if the copy or the rename failed. The caller may deliver again.
     * @throws IllegalArgumentException if the locator is malformed or names a folder under
     *                                  {@code ike-dev}
     */
    @Override
    public void deliver(String locator, UUID kourier, byte[] headHash, byte[] kourierFile) throws IOException {
        Target target = Target.parse(locator);
        String finalName = KourierTransport.fileName(kourier, headHash);
        String temporaryName = KourierTransport.temporaryName(finalName);
        Path local = Files.createTempFile(spool, "kourier-", ".spool");
        try {
            Files.write(local, kourierFile);
            try {
                run(copyCommand(local, target, temporaryName), "copy to " + target.host());
            } catch (IOException e) {
                try {
                    run(removeCommand(target, temporaryName), "clean up on " + target.host());
                } catch (IOException cleanup) {
                    e.addSuppressed(cleanup);
                }
                throw e;
            }
            run(renameCommand(target, temporaryName, finalName), "rename on " + target.host());
        } finally {
            Files.deleteIfExists(local);
        }
    }

    /**
     * The command that copies the local file to its temporary name on the host.
     *
     * @param local         the local file
     * @param target        where it goes
     * @param temporaryName the temporary file name
     * @return the argument list
     */
    public List<String> copyCommand(Path local, Target target, String temporaryName) {
        List<String> command = new ArrayList<>(List.of(scp, "-B", "-q", "-o", "BatchMode=yes"));
        command.addAll(options);
        command.addAll(List.of("--", local.toAbsolutePath().toString(),
                target.host() + ":" + target.path(temporaryName)));
        return List.copyOf(command);
    }

    /**
     * The command that runs one shell command on the host.
     *
     * @param target where it runs
     * @param remote the shell command
     * @return the argument list
     */
    private List<String> sshCommand(Target target, String remote) {
        List<String> command = new ArrayList<>(List.of(ssh, "-o", "BatchMode=yes"));
        command.addAll(options);
        command.addAll(List.of("--", target.host(), remote));
        return List.copyOf(command);
    }

    /**
     * The command that renames the temporary file to its final name on the host.
     *
     * @param target        where the file is
     * @param temporaryName the temporary file name
     * @param finalName     the final file name
     * @return the argument list
     */
    public List<String> renameCommand(Target target, String temporaryName, String finalName) {
        return sshCommand(target,
                "mv -f -- " + quote(target.path(temporaryName)) + " " + quote(target.path(finalName)));
    }

    /**
     * The command that removes a temporary file a failed copy may have left on the host.
     *
     * @param target        where the file is
     * @param temporaryName the temporary file name
     * @return the argument list
     */
    public List<String> removeCommand(Target target, String temporaryName) {
        return sshCommand(target, "rm -f -- " + quote(target.path(temporaryName)));
    }

    private static String quote(String path) {
        return "'" + path + "'";
    }

    private void run(List<String> command, String what) throws IOException {
        Path output = Files.createTempFile(spool, "command-", ".out");
        try {
            Process process = new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .redirectInput(ProcessBuilder.Redirect.from(new File("/dev/null")))
                    .redirectOutput(output.toFile())
                    .start();
            boolean finished;
            try {
                finished = process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                process.destroyForcibly();
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted during the " + what + ".", e);
            }
            if (!finished) {
                process.destroyForcibly();
                throw new IOException("The " + what + " did not finish within " + timeout + ".");
            }
            if (process.exitValue() != 0) {
                String said = Files.readString(output, StandardCharsets.UTF_8).strip();
                throw new IOException("The " + what + " failed with exit code " + process.exitValue()
                        + (said.isEmpty() ? "." : ": " + said));
            }
        } finally {
            Files.deleteIfExists(output);
        }
    }
}
