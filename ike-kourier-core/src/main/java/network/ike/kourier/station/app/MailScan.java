package network.ike.kourier.station.app;

import network.ike.kourier.KourierException;
import network.ike.kourier.mail.imap.MailLaunchService;
import network.ike.kourier.runner.Launcher;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;

/**
 * Scans a station's mailbox at the mailbox's interval and launches a kourier for each new message.
 * The station runner calls it at the start of every pass; it scans only when a scan is due, so a
 * station that makes a pass every few seconds asks the mail server every few minutes.
 *
 * <p><b>What a scan reads.</b> The first scan reads the mail received from the mailbox's
 * {@link StationMail#since() since} time on. Each later scan reads from the start of the last scan
 * that succeeded, less {@link #OVERLAP}, and never from before the since time. The overlap
 * allows for a mail server whose clock differs from this machine's and for a message the server
 * shows a little after the time it stamps on it. A message that two scans both read is launched
 * once: the launch service asks the station whether it holds the kourier first. A station that was
 * stopped for a time catches up at its next scan.
 *
 * <p><b>A scan that fails</b> is recorded with the time and the reason, reported to the runner,
 * and tried again when the next scan is due, not at the next pass: a mail server that refuses a
 * sign-in is not asked again every few seconds.
 *
 * <p>After each scan the state file is written, by a temporary file and a rename, so the
 * station's command can say how far the mailbox has been read.
 */
public final class MailScan implements Launcher {

    /** How far before the start of the last scan the next one reads. */
    public static final Duration OVERLAP = Duration.ofMinutes(10);

    /**
     * How far a mailbox has been read and what the last scan did.
     *
     * @param scannedThrough the start of the last scan that succeeded, or empty before the first
     * @param lastLaunched   the number of kouriers that scan launched
     * @param launched       the number of kouriers launched by every scan so far
     * @param lastFailureAt  the time of a scan that failed since the last one that succeeded, or
     *                       empty when the last scan succeeded
     * @param lastFailure    why that scan failed, or the empty string
     */
    public record State(Optional<Instant> scannedThrough, int lastLaunched, long launched,
                        Optional<Instant> lastFailureAt, String lastFailure) {

        /** The state of a mailbox that has not been scanned. */
        public static final State NONE = new State(Optional.empty(), 0, 0L, Optional.empty(), "");

        /**
         * Reads a state file.
         *
         * @param file the file
         * @return the state, or {@link #NONE} when the file does not exist or cannot be read: a
         *         scan then reads from the mailbox's since time, which launches nothing twice
         */
        public static State read(Path file) {
            if (!Files.isRegularFile(file)) {
                return NONE;
            }
            Properties properties = new Properties();
            try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                properties.load(reader);
                return new State(instant(properties, "scanned.through"),
                        Integer.parseInt(properties.getProperty("last.launched", "0").strip()),
                        Long.parseLong(properties.getProperty("launched", "0").strip()),
                        instant(properties, "last.failure.at"), properties.getProperty("last.failure", ""));
            } catch (IOException | IllegalArgumentException | DateTimeParseException e) {
                return NONE;
            }
        }

        private static Optional<Instant> instant(Properties properties, String key) {
            String value = properties.getProperty(key, "").strip();
            return value.isEmpty() ? Optional.empty() : Optional.of(Instant.parse(value));
        }

        private void write(Path file) {
            StringBuilder text = new StringBuilder();
            text.append("# Written by the running station after each scan of its mailbox.\n");
            StationMail.line(text, "scanned.through", scannedThrough.map(Instant::toString).orElse(""));
            StationMail.line(text, "last.launched", String.valueOf(lastLaunched));
            StationMail.line(text, "launched", String.valueOf(launched));
            StationMail.line(text, "last.failure.at", lastFailureAt.map(Instant::toString).orElse(""));
            StationMail.line(text, "last.failure", lastFailure.replace('\n', ' ').replace('\r', ' '));
            try {
                Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
                Files.writeString(temporary, text.toString(), StandardCharsets.UTF_8);
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException e) {
                throw new KourierException("The station's mail state file cannot be written: " + file, e);
            }
        }
    }

    private final MailLaunchService service;
    private final StationMail mail;
    private final Path stateFile;
    private Instant nextScan;

    /**
     * Makes the scan. Nothing is read until the first pass.
     *
     * @param service   the mail adapter service, which reads the mailbox and launches into the station
     * @param mail      the mailbox
     * @param stateFile the file the state is kept in
     */
    public MailScan(MailLaunchService service, StationMail mail, Path stateFile) {
        this.service = Objects.requireNonNull(service, "service");
        this.mail = Objects.requireNonNull(mail, "mail");
        this.stateFile = Objects.requireNonNull(stateFile, "stateFile");
    }

    /**
     * Scans the mailbox when a scan is due, and does nothing otherwise.
     *
     * @param now the time of the pass
     * @throws IOException      if the mailbox cannot be read
     * @throws KourierException if the password cannot be had or the station refuses a commit
     */
    @Override
    public synchronized void launch(Instant now) throws IOException {
        if (nextScan != null && now.isBefore(nextScan)) {
            return;
        }
        nextScan = now.plus(mail.scanInterval());
        State before = State.read(stateFile);
        Instant since = before.scannedThrough().map(through -> through.minus(OVERLAP))
                .filter(from -> from.isAfter(mail.since())).orElse(mail.since());
        try {
            int launched = service.scan(since).launched().size();
            new State(Optional.of(now), launched, before.launched() + launched, Optional.empty(), "")
                    .write(stateFile);
        } catch (IOException | RuntimeException e) {
            new State(before.scannedThrough(), before.lastLaunched(), before.launched(), Optional.of(now),
                    e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()).write(stateFile);
            throw e;
        }
    }
}
