package network.ike.kourier.station.app;

import network.ike.kourier.KourierException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * A password kept in the macOS Keychain as a generic password, read with the system's
 * {@code security} command each time it is asked for.
 *
 * <p>The password is never kept by this class, never logged, and no message this class writes
 * contains it. The person puts it in the Keychain themself, with the command {@link #addCommand()}
 * gives: that command asks for the password and does not show it, so it reaches no file, no
 * command line and no shell history.
 *
 * <p>A station runs as a launchd agent of the person's own session, where the login Keychain is
 * open. An item made by {@code security} is read by {@code security} without a question on the
 * screen.
 *
 * <p><b>Limit.</b> The {@code security} command prints a password that has characters outside
 * ASCII as hexadecimal digits, which this class does not turn back. The passwords mail services
 * make for one application are ASCII.
 */
public final class KeychainPassword implements Supplier<String> {

    /** The system's {@code security} command. */
    public static final String SECURITY = "/usr/bin/security";

    private static final int ITEM_NOT_FOUND = 44;
    private static final int INTERACTION_NOT_ALLOWED = 36;

    private final String program;
    private final String service;
    private final String account;
    private final Duration timeout;

    /**
     * Names a Keychain item.
     *
     * @param program the {@code security} executable
     * @param service the item's service name
     * @param account the item's account name
     * @param timeout how long the command may take before it is stopped
     */
    public KeychainPassword(String program, String service, String account, Duration timeout) {
        this.program = Objects.requireNonNull(program, "program");
        this.service = Objects.requireNonNull(service, "service");
        this.account = Objects.requireNonNull(account, "account");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
    }

    /**
     * The password of a station's mailbox, read with a given {@code security} executable.
     *
     * @param program the {@code security} executable, or null for the system's
     * @param mail    the mailbox
     * @return the Keychain item whose service name the mailbox gives and whose account name is the
     *         mailbox's sign-in name
     */
    public static KeychainPassword of(String program, StationMail mail) {
        return new KeychainPassword(program == null ? SECURITY : program, mail.keychainService(),
                mail.imap().user(), Duration.ofSeconds(20));
    }

    /**
     * Reads the password from the Keychain.
     *
     * @return the password
     * @throws KourierException if the Keychain has no such item, may not be read, or does not answer
     *                          in time; the message says which, and never contains a password
     */
    @Override
    public String get() {
        Answer answer = run(List.of(program, "find-generic-password", "-s", service, "-a", account, "-w"));
        if (answer.exit() == 0) {
            String password = answer.output();
            if (password.endsWith("\n")) {
                password = password.substring(0, password.length() - 1);
            }
            if (password.endsWith("\r")) {
                password = password.substring(0, password.length() - 1);
            }
            if (!password.isEmpty()) {
                return password;
            }
            throw new KourierException("The Keychain item " + named() + " holds an empty password.");
        }
        if (answer.exit() == ITEM_NOT_FOUND) {
            throw new KourierException("The Keychain has no password " + named() + ". Put it there with: "
                    + addCommand());
        }
        if (answer.exit() == INTERACTION_NOT_ALLOWED) {
            throw new KourierException("The Keychain may not be read from here for the password " + named()
                    + ": the login Keychain is locked, or this is not the person's own session.");
        }
        if (answer.timedOut()) {
            throw new KourierException("The Keychain did not answer within " + timeout.toSeconds()
                    + " seconds for the password " + named() + ". A question may be waiting on this Mac's screen.");
        }
        throw new KourierException("The Keychain did not give the password " + named() + ": " + program
                + " ended with code " + answer.exit() + ".");
    }

    /**
     * Whether the Keychain has the item. The password is not read.
     *
     * @return true when the item exists
     */
    public boolean present() {
        return run(List.of(program, "find-generic-password", "-s", service, "-a", account)).exit() == 0;
    }

    /**
     * The command a person runs to put the password in the Keychain, or to replace it. The command
     * asks for the password and does not show it.
     *
     * @return the command line, with the service and account names quoted for a shell
     */
    public String addCommand() {
        return "security add-generic-password -U -s " + quoted(service) + " -a " + quoted(account) + " -w";
    }

    /**
     * The command a person runs to take the password out of the Keychain.
     *
     * @return the command line, with the service and account names quoted for a shell
     */
    public String deleteCommand() {
        return "security delete-generic-password -s " + quoted(service) + " -a " + quoted(account);
    }

    private String named() {
        return "for " + account + " under the service name " + service;
    }

    private static String quoted(String word) {
        return "'" + word.replace("'", "'\\''") + "'";
    }

    /** What a run of the command answered. The output of a run that reads the password is the password. */
    private record Answer(int exit, String output, boolean timedOut) {
    }

    private Answer run(List<String> command) {
        try {
            Process process = new ProcessBuilder(command)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .redirectInput(ProcessBuilder.Redirect.from(new java.io.File("/dev/null"))).start();
            // The command writes one short line, so reading it after the wait cannot block the command.
            if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                return new Answer(-1, "", true);
            }
            return new Answer(process.exitValue(),
                    new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8), false);
        } catch (IOException e) {
            throw new KourierException("The Keychain cannot be asked: " + program + " could not be run.", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new KourierException("Interrupted while the Keychain was asked.", e);
        }
    }
}
