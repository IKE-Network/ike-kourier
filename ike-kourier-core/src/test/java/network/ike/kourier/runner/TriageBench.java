package network.ike.kourier.runner;

import network.ike.kourier.Commit;
import network.ike.kourier.CommitBuilder;
import network.ike.kourier.Ids;
import network.ike.kourier.KourierFile;
import network.ike.kourier.KourierPattern;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.KourierView;
import network.ike.kourier.MailKourier;
import network.ike.kourier.ServiceKey;
import network.ike.kourier.effect.DispositionEffects;
import network.ike.kourier.effect.EffectorService;
import network.ike.kourier.effect.ImapEffector;
import network.ike.kourier.kernel.Kernel;
import network.ike.kourier.keys.FileKeyVault;
import network.ike.kourier.mail.imap.ImapMailAdapter;
import network.ike.kourier.mail.imap.ImapSettings;
import network.ike.kourier.mail.imap.MailLaunchService;
import network.ike.kourier.station.file.FileKourierStation;
import network.ike.kourier.policy.EvreteTurnPolicy;
import network.ike.kourier.registry.LiveRegistry;
import network.ike.kourier.registry.RegistryFileWriter;
import network.ike.kourier.registry.ServiceDeclaration;
import network.ike.kourier.service.language.ClaudeDispositionModel;
import network.ike.kourier.service.language.LanguageService;
import network.ike.kourier.service.scoring.ScoringHistory;
import network.ike.kourier.service.scoring.ScoringService;
import network.ike.kourier.transport.FileKourierTransport;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * What the runner tests share: the IMAP server and the stand-in for the model on 127.0.0.1, one
 * invented message, a key vault and a registry file under the test's temporary folder, and the
 * real services of mail triage. It is set up as the end-to-end test sets its pieces up. Nothing
 * leaves this machine.
 *
 * <p>The services are declared on one station or on two. With two, station A hosts the mail adapter
 * and the scoring service, and station B hosts the language service, the kernel, the effector and
 * the curator. One vault holds every service's key, to keep the tests short: no test depends on
 * where a private key rests.
 */
final class TriageBench implements AutoCloseable {

    private static final UUID NAMESPACE = Ids.t5(Ids.STARTER_SET, "Service runner test services");
    static final UUID MAIL_ADAPTER = Ids.t5(NAMESPACE, "Test mail adapter");
    static final UUID SCORING = Ids.t5(NAMESPACE, "Test scoring service");
    static final UUID LANGUAGE = Ids.t5(NAMESPACE, "Test language service");
    static final UUID KERNEL = Ids.t5(NAMESPACE, "Test kernel");
    static final UUID CURATOR = Ids.t5(NAMESPACE, "Test curator");
    static final UUID EFFECTOR = Ids.t5(NAMESPACE, "Test effector");

    static final UUID TOPIC = KourierTerm.MAIL_TRIAGE.id();
    static final String MESSAGE_IDENTIFIER = "venue-7731@mail.example.org";
    static final UUID KOURIER = MailKourier.kourierId(MESSAGE_IDENTIFIER);

    private static final Instant RECEIVED = Instant.parse("2026-12-08T10:00:00Z");
    private static final String REASON = "The sender waits for the owner to say whether a room booking stands.";
    private static final byte[] RAW = (String.join("\r\n",
            "Message-ID: <" + MESSAGE_IDENTIFIER + ">",
            "Date: Tue, 08 Dec 2026 09:59:56 +0000",
            "From: Robin Example <robin@example.org>",
            "To: Owner Example <owner@example.net>",
            "Subject: Spring workshop venue",
            "MIME-Version: 1.0",
            "Content-Type: text/plain; charset=utf-8",
            "",
            "Hello,",
            "",
            "Please confirm that the lakeside room is held for the ninth of March.",
            "I will release the booking on Friday if I hear nothing from you.",
            "",
            "Robin") + "\r\n").getBytes(StandardCharsets.UTF_8);

    final LocalMailServer mail;
    final LocalMessagesApi api;
    final EvreteTurnPolicy policy;
    final FileKeyVault vault;
    final LiveRegistry registry;
    final FileKourierTransport transport = new FileKourierTransport();
    final Path folderA;
    final Path folderB;
    final String locatorA;
    final String locatorB;
    final ScoringService scoring;
    final LanguageService language;
    final Kernel kernel;
    final EffectorService effector;
    private final long hopBudget;

    /**
     * Starts the servers, puts the one message in the INBOX, and makes the keys, the registry
     * file and the services.
     *
     * @param folder    the test's temporary folder
     * @param twoStations  whether the services are declared on two stations
     * @param hopBudget the hop budget of the kouriers the launcher launches
     */
    TriageBench(Path folder, boolean twoStations, long hopBudget) throws Exception {
        this.hopBudget = hopBudget;
        mail = new LocalMailServer();
        mail.deliver("INBOX", RAW, RECEIVED);
        api = new LocalMessagesApi();
        api.answerTool(KourierTerm.REPLY_NEEDED.termName(), REASON);

        vault = new FileKeyVault(folder.resolve("vault"));
        Map<UUID, List<ServiceKey>> histories = new LinkedHashMap<>();
        for (UUID service : List.of(MAIL_ADAPTER, SCORING, LANGUAGE, KERNEL, CURATOR, EFFECTOR)) {
            vault.enroll(service);
            histories.put(service, vault.history(service));
        }
        language = LanguageService.of(vault, LANGUAGE, new ClaudeDispositionModel(api.baseUrl(),
                ClaudeDispositionModel.DEFAULT_MODEL, () -> "dummy-key-for-the-local-stand-in"));

        folderA = folder.resolve("station-a");
        folderB = folder.resolve("station-b");
        locatorA = folderA.resolve(FileKourierStation.DELIVERY_FOLDER).toUri().toString();
        locatorB = twoStations ? folderB.resolve(FileKourierStation.DELIVERY_FOLDER).toUri().toString() : locatorA;
        Set<UUID> assertOnly = Set.of(KourierTerm.ASSERT_MOVE.id(), KourierTerm.RETRACT_MOVE.id(),
                KourierTerm.REFINE_MOVE.id());
        Set<UUID> curatorMoves = Set.of(KourierTerm.ASSERT_MOVE.id(), KourierTerm.CHALLENGE_MOVE.id(),
                KourierTerm.CONCEDE_MOVE.id(), KourierTerm.RETRACT_MOVE.id());
        String view = "development latest";
        List<ServiceDeclaration> declarations = List.of(
                new ServiceDeclaration(MAIL_ADAPTER, KourierTerm.MAIL_ADAPTER_SERVICE.id(), TOPIC, Set.of(), 1,
                        locatorA, false, view),
                new ServiceDeclaration(SCORING, KourierTerm.SCORING_SERVICE.id(), TOPIC, assertOnly, 2,
                        locatorA, false, view),
                new ServiceDeclaration(LANGUAGE, KourierTerm.LANGUAGE_SERVICE.id(), TOPIC, assertOnly, 3,
                        locatorB, true, language.coordinateSignature()),
                new ServiceDeclaration(KERNEL, KourierTerm.KERNEL_SERVICE.id(), TOPIC, Set.of(), 4,
                        locatorB, false, view),
                new ServiceDeclaration(CURATOR, KourierTerm.CURATOR_SERVICE.id(), TOPIC, curatorMoves, 5,
                        locatorB, true, view),
                new ServiceDeclaration(EFFECTOR, KourierTerm.EFFECTOR_SERVICE.id(), TOPIC, Set.of(), 6,
                        locatorB, false, view));
        Path registryFile = folder.resolve("services.registry.pb");
        RegistryFileWriter.write(registryFile, declarations, histories, CURATOR,
                Instant.parse("2026-12-01T00:00:00Z").toEpochMilli());
        registry = new LiveRegistry(registryFile, UUID::equals);
        if (registry.lastLoadError().isPresent()) {
            throw registry.lastLoadError().get();
        }

        policy = new EvreteTurnPolicy(Set.of(CURATOR));
        scoring = ScoringService.of(vault, SCORING, ScoringHistory.empty());
        kernel = new Kernel(vault.serviceKey(KERNEL), policy, registry);
        effector = new EffectorService(vault.serviceKey(EFFECTOR),
                new ImapEffector(new network.ike.kourier.effect.ImapSettings(LocalMailServer.ACCOUNT, "127.0.0.1",
                        mail.port(), network.ike.kourier.effect.ImapSettings.Security.LOOPBACK_PLAINTEXT,
                        LocalMailServer.USER).withEnabled(true), mail.password(),
                        DispositionEffects.conservativeDefault()),
                Set.of(KERNEL));
    }

    /**
     * A launcher that scans the INBOX and launches into a station.
     *
     * @param station the station the kouriers are launched into
     * @return the launcher, to register with the mail adapter's service
     */
    Launcher launcher(FileKourierStation station) {
        MailLaunchService service = new MailLaunchService(new ImapMailAdapter(new ImapSettings(
                LocalMailServer.ACCOUNT, "127.0.0.1", mail.port(), ImapSettings.Security.NONE, LocalMailServer.USER,
                List.of("INBOX"), "Sent"), mail.password()), registry, vault.serviceKey(MAIL_ADAPTER),
                policy.policy(), hopBudget, station);
        return now -> service.scan(Instant.EPOCH);
    }

    /**
     * A runner with every service of mail triage on station A.
     *
     * @param station station A
     * @return the builder, for a test to add to
     */
    StationRunner.Builder allOn(FileKourierStation station) {
        return StationRunner.on(station, registry)
                .launcher(MAIL_ADAPTER, launcher(station))
                .service(Phase.CONTRIBUTE, scoring)
                .service(Phase.CONTRIBUTE, language)
                .service(Phase.CLOSE, kernel)
                .service(Phase.EFFECT, effector)
                .transport(transport);
    }

    /**
     * The curator's ratification of the language service's recommendation, built as the
     * end-to-end test builds it: a Concede move on the Reply needed recommendation, with the
     * kourier's one head as its prior commit.
     *
     * @param surfaced the kourier's commits after the kernel surfaced it
     * @return the curator's signed commit
     */
    Commit ratification(List<Commit> surfaced) {
        List<Commit> heads = KourierFile.heads(surfaced);
        if (heads.size() != 1) {
            throw new IllegalStateException("A surfaced kourier has one head.");
        }
        Commit head = heads.getFirst();
        UUID concede = KourierTerm.CONCEDE_MOVE.id();
        UUID choose = KourierTerm.CHOOSE_DISPOSITION.id();
        UUID reply = KourierTerm.REPLY_NEEDED.id();
        UUID replyRec = MailKourier.recommendationId(KOURIER, LANGUAGE, KOURIER, KourierTerm.ASSERT_MOVE.id(),
                choose, reply);
        UUID ratification = MailKourier.recommendationId(KOURIER, CURATOR, replyRec, concede, choose, reply);
        return new CommitBuilder(KOURIER, CURATOR, KourierTerm.KOURIER_MODULE.id(), head.time() + 60_000,
                List.of(head))
                .semantic(ratification, KourierPattern.RECOMMENDATION, replyRec,
                        concede, choose, KourierTerm.CONCEPT_SELECTION.id(), reply,
                        KourierTerm.GROUND_NOT_APPLICABLE.id(), KourierTerm.AES_256_GCM_CIPHER.id(), new byte[0],
                        List.of(head.id()), List.of())
                .seal(vault.serviceKey(CURATOR));
    }

    /**
     * The curator's retraction of every assertion the services made: one Retract move on each
     * Assert move in the kourier, in one bundle, with the kourier's one head as its prior
     * commit.
     *
     * @param surfaced the kourier's commits after the kernel surfaced it
     * @return the curator's signed commit
     */
    Commit retraction(List<Commit> surfaced) {
        List<Commit> heads = KourierFile.heads(surfaced);
        if (heads.size() != 1) {
            throw new IllegalStateException("A surfaced kourier has one head.");
        }
        Commit head = heads.getFirst();
        UUID retract = KourierTerm.RETRACT_MOVE.id();
        UUID choose = KourierTerm.CHOOSE_DISPOSITION.id();
        CommitBuilder builder = new CommitBuilder(KOURIER, CURATOR, KourierTerm.KOURIER_MODULE.id(),
                head.time() + 60_000, List.of(head));
        for (KourierView.Entry entry : KourierView.of(surfaced).latest(KourierPattern.RECOMMENDATION)) {
            if (!KourierTerm.ASSERT_MOVE.id().equals(
                    Ids.uuid(entry.field(KourierPattern.RECOMMENDATION, "Dialog move").getPublicId()))) {
                continue;
            }
            UUID value = Ids.uuid(entry.field(KourierPattern.RECOMMENDATION, "Recommended value").getPublicId());
            builder.semantic(MailKourier.recommendationId(KOURIER, CURATOR, entry.semantic(), retract, choose, value),
                    KourierPattern.RECOMMENDATION, entry.semantic(),
                    retract, choose, KourierTerm.CONCEPT_SELECTION.id(), value,
                    KourierTerm.GROUND_NOT_APPLICABLE.id(), KourierTerm.AES_256_GCM_CIPHER.id(), new byte[0],
                    List.of(head.id()), List.of());
        }
        return builder.seal(vault.serviceKey(CURATOR));
    }

    /**
     * Puts a whole kourier file into a delivery folder, as a person's inbox would.
     *
     * @param locator the delivery folder
     * @param file    the commits of the file
     */
    void deliver(String locator, List<Commit> file) throws IOException {
        List<Commit> ordered = KourierFile.order(file);
        transport.deliver(locator, KOURIER, KourierFile.heads(ordered).getLast().hash(), KourierFile.bytes(ordered));
    }

    /**
     * The commits of a kourier that a service wrote, in canonical order.
     *
     * @param commits the kourier's commits
     * @param service the service
     * @return the service's commits
     */
    static List<Commit> by(List<Commit> commits, UUID service) {
        List<Commit> result = new ArrayList<>();
        for (Commit commit : KourierFile.order(commits)) {
            if (commit.author().equals(service)) {
                result.add(commit);
            }
        }
        return result;
    }

    /**
     * The latest Round close of a round, or null when the round is not closed.
     *
     * @param commits the kourier's commits
     * @param round   the round number, from one
     * @return the Round close entry, or null
     */
    static KourierView.Entry roundClose(List<Commit> commits, long round) {
        List<KourierView.Entry> versions = KourierView.of(commits).history(MailKourier.roundCloseId(KOURIER, round));
        return versions.isEmpty() ? null : versions.getLast();
    }

    /**
     * The UUIDs of an identifier-list field.
     *
     * @param idList the field
     * @return the UUIDs, in order
     */
    static List<UUID> uuids(dev.ikm.tinkar.schema.Field idList) {
        List<UUID> ids = new ArrayList<>();
        for (dev.ikm.tinkar.schema.PublicId id : idList.getPublicIds().getPublicIdsList()) {
            ids.add(Ids.uuid(id));
        }
        return ids;
    }

    /** Stops the servers and the policy's rule service. */
    @Override
    public void close() {
        policy.close();
        api.close();
        mail.close();
    }
}
