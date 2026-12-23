package network.ike.kourier.station.app;

import network.ike.kourier.Commit;
import network.ike.kourier.Ids;
import network.ike.kourier.KourierException;
import network.ike.kourier.KourierFile;
import network.ike.kourier.KourierPattern;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.KourierView;
import network.ike.kourier.golden.KourierDump;
import network.ike.kourier.station.app.StationSettings.ServiceKind;
import network.ike.kourier.station.file.FileKourierStation;
import network.ike.kourier.registry.LiveRegistry;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * What a station says about itself, as the JSON and text the Kourier Dashboard reads.
 *
 * <p>An inspection only reads. It opens the station's folder as a second reader beside a running
 * station, takes nothing in, and writes nothing there. It holds no content grant and reads no
 * message content and no grounds text: of a message it gives the Subject line and the Sender,
 * which the kourier keeps in the clear.
 */
public final class StationInspection {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** The state of a kourier, as the dashboard names it. */
    public enum State {
        /** Services are still writing, or a round waits to be closed. */
        IN_DIALOG,
        /** The kernel's last round went to the curator, and nothing has been written since. */
        WAITING_FOR_CURATOR,
        /** The thread settled on a disposition. */
        SETTLED,
        /** The curator closed the thread without a settled assertion. */
        CLOSED_UNSETTLED,
        /** The kourier used up its hop budget and waits for a person. */
        SET_ASIDE
    }

    private StationInspection() {
    }

    /**
     * Writes the status file of a running station, by a temporary file and a rename.
     *
     * @param home     the station's home
     * @param pid      the station's process
     * @param started  when the station started
     * @param lastPass the time of the pass just made, or null when the station has started and has
     *                 not finished its first pass
     * @param failures the failures of that pass, in words
     */
    static void writeRunning(StationHome home, long pid, Instant started, Instant lastPass, List<String> failures) {
        ObjectNode status = JSON.createObjectNode();
        status.put("pid", pid);
        status.put("startedAt", started.toString());
        if (lastPass == null) {
            status.putNull("lastPassAt");
        } else {
            status.put("lastPassAt", lastPass.toString());
        }
        ArrayNode list = status.putArray("lastPassFailures");
        for (String failure : failures) {
            list.add(failure);
        }
        try {
            Path temporary = home.status().resolveSibling("status.json.tmp");
            Files.writeString(temporary, JSON.writeValueAsString(status), StandardCharsets.UTF_8);
            Files.move(temporary, home.status(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException | JacksonException e) {
            throw new KourierException("The station's status file cannot be written: " + home.status(), e);
        }
    }

    /**
     * Removes the status file when a station stops.
     *
     * @param home the station's home
     */
    static void clearRunning(StationHome home) {
        try {
            Files.deleteIfExists(home.status());
        } catch (IOException e) {
            // A status file left behind names a process that is gone, which reads as stopped.
        }
    }

    /**
     * The station's status: whether it is set up and running, when it last made a pass, how many
     * kouriers it holds in each state, and its services.
     *
     * @param home    the station's home
     * @param agent   the station's launchd agent
     * @param version the version of the station's software
     * @return one JSON object
     */
    public static String status(StationHome home, LaunchAgent agent, String version) {
        ObjectNode status = JSON.createObjectNode();
        status.put("machine", StationHome.machine());
        status.put("station", home.name());
        status.put("version", version);
        status.put("home", home.folder().toString());
        status.put("initialised", home.initialised());
        status.put("agentInstalled", agent.installed());

        JsonNode running = running(home);
        status.put("running", running != null);
        if (running == null) {
            status.putNull("pid");
            status.putNull("startedAt");
            status.putNull("lastPassAt");
            status.putArray("lastPassFailures");
        } else {
            status.set("pid", running.get("pid"));
            status.set("startedAt", running.get("startedAt"));
            status.set("lastPassAt", running.get("lastPassAt"));
            status.set("lastPassFailures", running.get("lastPassFailures"));
        }

        int outstanding = 0;
        int atRest = 0;
        int setAside = 0;
        int kouriers = 0;
        ArrayNode services = JSON.createArrayNode();
        if (home.initialised()) {
            for (Row row : rows(home)) {
                kouriers++;
                switch (row.state()) {
                    case IN_DIALOG, WAITING_FOR_CURATOR -> outstanding++;
                    case SETTLED, CLOSED_UNSETTLED -> atRest++;
                    case SET_ASIDE -> setAside++;
                }
            }
            StationSettings settings = StationSettings.read(home.settings());
            for (Map.Entry<ServiceKind, UUID> service : settings.services().entrySet()) {
                ObjectNode one = services.addObject();
                one.put("service", service.getValue().toString());
                one.put("name", service.getKey().label());
                one.put("kind", kind(service.getKey()).termName());
            }
        }
        status.put("kouriers", kouriers);
        status.put("outstanding", outstanding);
        status.put("atRest", atRest);
        status.put("setAside", setAside);
        status.put("deadLetters", deadLetters(home));
        status.put("inFleet", Files.isRegularFile(home.fleet()));
        status.set("services", services);
        // The mailbox the station reads, when it reads one: its settings and how far it has been read.
        StationMailbox.summary(home).ifPresent(mail -> status.set("mail", mail));
        return write(status);
    }

    /**
     * The status of every station created on this machine.
     *
     * @param root    the machine's kourier folder
     * @param agents  gives the launchd agent of a station
     * @param version the version of the station software
     * @return one JSON array of status objects, in name order
     */
    public static String stations(KourierRoot root, java.util.function.Function<StationHome, LaunchAgent> agents,
                               String version) {
        ArrayNode array = JSON.createArrayNode();
        for (StationHome home : root.stations()) {
            try {
                array.add(JSON.readTree(status(home, agents.apply(home), version)));
            } catch (JacksonException e) {
                throw new KourierException("A station's status could not be read back.", e);
            }
        }
        return write(array);
    }

    /**
     * The station's kouriers, most recently changed first.
     *
     * @param home the station's home
     * @return one JSON array, empty when the station is not set up
     */
    public static String kouriers(StationHome home) {
        ArrayNode array = JSON.createArrayNode();
        if (home.initialised()) {
            List<Row> rows = new ArrayList<>(rows(home));
            rows.sort((a, b) -> b.lastChange().compareTo(a.lastChange()));
            for (Row row : rows) {
                ObjectNode one = array.addObject();
                one.put("kourier", row.kourier().toString());
                one.put("subject", row.subject());
                one.put("sender", row.sender());
                one.put("state", row.state().name());
                if (row.disposition() == null) {
                    one.putNull("disposition");
                } else {
                    one.put("disposition", row.disposition());
                }
                one.put("commits", row.commits());
                one.put("hopBudget", row.hopBudget());
                one.put("rounds", row.rounds());
                one.put("heads", row.heads());
                one.put("lastChange", row.lastChange().toString());
            }
        }
        return write(array);
    }

    /**
     * A readable dump of one kourier's chain, with the station's services named by their roles.
     *
     * @param home    the station's home
     * @param kourier the kourier's UUID
     * @return the dump
     * @throws KourierException if the station is not set up or does not hold the kourier
     */
    public static String show(StationHome home, UUID kourier) {
        FileKourierStation station = open(home);
        List<Commit> commits = station.commits(kourier)
                .orElseThrow(() -> new KourierException("This station holds no kourier " + kourier + "."));
        return KourierDump.kourier(commits, serviceNames(home));
    }

    /**
     * The name a person reads for each service the station knows: those of the fleet's
     * configuration, and the station's own.
     *
     * @param home the station's home
     * @return the names, by service
     */
    static Map<UUID, String> serviceNames(StationHome home) {
        Map<UUID, String> names = new LinkedHashMap<>();
        StationSettings settings = StationSettings.read(home.settings());
        if (Files.isRegularFile(home.fleet())) {
            names.putAll(FleetConfiguration.read(home.fleet()).serviceNames());
        }
        for (Map.Entry<ServiceKind, UUID> service : settings.services().entrySet()) {
            names.putIfAbsent(service.getValue(), settings.station() + " " + service.getKey().label().toLowerCase());
        }
        return names;
    }

    /** One kourier, as a row of the dashboard's table. */
    private record Row(UUID kourier, String subject, String sender, State state, String disposition, int commits,
                       long hopBudget, int rounds, int heads, Instant lastChange) {
    }

    /**
     * Opens the station of a home that has been set up, to read it.
     *
     * @param home the station's home
     * @return the station
     * @throws KourierException if the home is not set up or its registry cannot be read
     */
    static FileKourierStation open(StationHome home) {
        if (!home.initialised()) {
            throw new KourierException("The station at " + home.folder() + " has not been created.");
        }
        LiveRegistry registry = new LiveRegistry(home.registry(), UUID::equals);
        if (registry.lastLoadError().isPresent()) {
            throw registry.lastLoadError().get();
        }
        return FileKourierStation.open(home.station(), registry);
    }

    private static List<Row> rows(StationHome home) {
        FileKourierStation station = open(home);
        StationSettings settings = StationSettings.read(home.settings());
        // The kernel may be a service of another station of the fleet.
        java.util.Set<UUID> kernels = new java.util.LinkedHashSet<>();
        if (settings.services().get(ServiceKind.KERNEL) != null) {
            kernels.add(settings.services().get(ServiceKind.KERNEL));
        }
        if (Files.isRegularFile(home.fleet())) {
            for (StationCard card : FleetConfiguration.read(home.fleet()).stations()) {
                for (StationCard.Service service : card.services()) {
                    if (service.role() == ServiceKind.KERNEL) {
                        kernels.add(service.service());
                    }
                }
            }
        }
        List<Row> rows = new ArrayList<>();
        for (UUID kourier : station.kouriers()) {
            Optional<List<Commit>> held = station.commits(kourier);
            if (held.isEmpty() || held.get().isEmpty()) {
                continue;
            }
            rows.add(row(kourier, KourierFile.order(held.get()), station.isSetAside(kourier), kernels,
                    changed(station, kourier)));
        }
        return rows;
    }

    /**
     * When the station last wrote the kourier's file. A service stamps a commit from the commits
     * before it and not from a clock, so the commits' own times do not say when they arrived.
     */
    private static Instant changed(FileKourierStation station, UUID kourier) {
        try {
            Optional<Path> file = station.file(kourier);
            if (file.isPresent()) {
                return Files.getLastModifiedTime(file.get()).toInstant().truncatedTo(ChronoUnit.SECONDS);
            }
        } catch (IOException e) {
            // The epoch says the time is not known.
        }
        return Instant.EPOCH;
    }

    private static Row row(UUID kourier, List<Commit> ordered, boolean setAside, java.util.Set<UUID> kernels,
                           Instant changed) {
        KourierView view = KourierView.of(ordered);
        String subject = "";
        String sender = "";
        List<KourierView.Entry> messages = view.latest(KourierPattern.MAIL_MESSAGE);
        if (!messages.isEmpty()) {
            subject = messages.getFirst().field(KourierPattern.MAIL_MESSAGE, "Subject line").getStringValue();
            sender = messages.getFirst().field(KourierPattern.MAIL_MESSAGE, "Sender").getStringValue();
        }
        long hopBudget = 0;
        for (KourierView.Entry envelope : view.history(kourier)) {
            if (envelope.patternId().equals(KourierPattern.KOURIER_ENVELOPE.id())) {
                hopBudget = envelope.field(KourierPattern.KOURIER_ENVELOPE, "Hop budget").getLong().getValue();
                break;
            }
        }
        List<KourierView.Entry> closes = view.latest(KourierPattern.ROUND_CLOSE);
        List<Commit> heads = KourierFile.heads(ordered);

        State state;
        String disposition = null;
        if (view.outstandingRequests().isEmpty()) {
            state = State.SETTLED;
            for (KourierView.Entry entry : view.latest(KourierPattern.KOURIER_DISPOSITION)) {
                UUID outcome = Ids.uuid(entry.field(KourierPattern.KOURIER_DISPOSITION, "Thread outcome").getPublicId());
                if (outcome.equals(KourierTerm.THREAD_CLOSED_UNSETTLED.id())) {
                    state = State.CLOSED_UNSETTLED;
                } else {
                    disposition = termName(Ids.uuid(
                            entry.field(KourierPattern.KOURIER_DISPOSITION, "Chosen disposition").getPublicId()));
                }
            }
        } else if (setAside) {
            state = State.SET_ASIDE;
        } else if (heads.size() == 1 && kernels.contains(heads.getFirst().author())
                && surfaced(view, heads.getFirst())) {
            state = State.WAITING_FOR_CURATOR;
        } else {
            state = State.IN_DIALOG;
        }
        return new Row(kourier, subject, sender, state, disposition, ordered.size(), hopBudget, closes.size(),
                heads.size(), changed);
    }

    /** Whether a commit wrote a Round close that routes to the curator. */
    private static boolean surfaced(KourierView view, Commit commit) {
        for (KourierView.Entry close : view.latest(KourierPattern.ROUND_CLOSE)) {
            if (close.commit().equals(commit.id())) {
                return KourierTerm.SURFACE_TO_CURATOR.id().equals(
                        Ids.uuid(close.field(KourierPattern.ROUND_CLOSE, "Routing decision").getPublicId()));
            }
        }
        return false;
    }

    private static String termName(UUID concept) {
        for (KourierTerm term : KourierTerm.values()) {
            if (term.id().equals(concept)) {
                return term.termName();
            }
        }
        return concept.toString();
    }

    private static KourierTerm kind(ServiceKind role) {
        return switch (role) {
            case MAIL_ADAPTER -> KourierTerm.MAIL_ADAPTER_SERVICE;
            case SCORING -> KourierTerm.SCORING_SERVICE;
            case KERNEL -> KourierTerm.KERNEL_SERVICE;
            case CURATOR -> KourierTerm.CURATOR_SERVICE;
        };
    }

    private static int deadLetters(StationHome home) {
        Path folder = home.station().resolve(FileKourierStation.DEAD_LETTER_FOLDER);
        if (!Files.isDirectory(folder)) {
            return 0;
        }
        try (Stream<Path> files = Files.list(folder)) {
            return (int) files.filter(file -> file.getFileName().toString().endsWith(".kourier.pb")).count();
        } catch (IOException e) {
            return 0;
        }
    }

    /**
     * Whether the station's process is alive.
     *
     * @param home the station's home
     * @return true while the process the status file names is alive
     */
    static boolean isRunning(StationHome home) {
        return running(home) != null;
    }

    /** What the status file says, when the process it names is alive; otherwise null. */
    private static JsonNode running(StationHome home) {
        if (!Files.isRegularFile(home.status())) {
            return null;
        }
        try {
            JsonNode status = JSON.readTree(Files.readString(home.status(), StandardCharsets.UTF_8));
            JsonNode pid = status.get("pid");
            if (pid == null || !pid.isNumber()) {
                return null;
            }
            Optional<ProcessHandle> process = ProcessHandle.of(pid.asLong());
            return process.isPresent() && process.get().isAlive() ? status : null;
        } catch (IOException | JacksonException e) {
            return null;
        }
    }

    private static String write(JsonNode json) {
        try {
            return JSON.writeValueAsString(json);
        } catch (JacksonException e) {
            throw new KourierException("The answer could not be written as JSON.", e);
        }
    }
}
