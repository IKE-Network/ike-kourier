package network.ike.kourier.runner;

import network.ike.kourier.Commit;
import network.ike.kourier.CommitBuilder;
import network.ike.kourier.Ids;
import network.ike.kourier.KourierFile;
import network.ike.kourier.KourierPattern;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.KourierView;
import network.ike.kourier.MailKourier;
import network.ike.kourier.StationKey;
import network.ike.kourier.effect.DispositionEffects;
import network.ike.kourier.effect.EffectorStation;
import network.ike.kourier.effect.ImapEffector;
import network.ike.kourier.kernel.Kernel;
import network.ike.kourier.keys.FileKeyVault;
import network.ike.kourier.mail.imap.ImapMailAdapter;
import network.ike.kourier.mail.imap.ImapSettings;
import network.ike.kourier.mail.imap.MailLaunchStation;
import network.ike.kourier.node.file.FileKourierNode;
import network.ike.kourier.policy.EvreteTurnPolicy;
import network.ike.kourier.registry.LiveRegistry;
import network.ike.kourier.registry.RegistryFileWriter;
import network.ike.kourier.registry.StationDeclaration;
import network.ike.kourier.station.language.ClaudeDispositionModel;
import network.ike.kourier.station.language.LanguageStation;
import network.ike.kourier.station.scoring.ScoringHistory;
import network.ike.kourier.station.scoring.ScoringStation;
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
 * real stations of mail triage. It is set up as the end-to-end test sets its pieces up. Nothing
 * leaves this machine.
 *
 * <p>The stations are declared on one node or on two. With two, node A hosts the mail adapter
 * and the scoring station, and node B hosts the language station, the kernel, the effector and
 * the curator. One vault holds every station's key, to keep the tests short: no test depends on
 * where a private key rests.
 */
final class TriageBench implements AutoCloseable {

    private static final UUID NAMESPACE = Ids.t5(Ids.STARTER_SET, "Station runner test stations");
    static final UUID MAIL_ADAPTER = Ids.t5(NAMESPACE, "Test mail adapter");
    static final UUID SCORING = Ids.t5(NAMESPACE, "Test scoring station");
    static final UUID LANGUAGE = Ids.t5(NAMESPACE, "Test language station");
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
    final ScoringStation scoring;
    final LanguageStation language;
    final Kernel kernel;
    final EffectorStation effector;
    private final long hopBudget;

    /**
     * Starts the servers, puts the one message in the INBOX, and makes the keys, the registry
     * file and the stations.
     *
     * @param folder    the test's temporary folder
     * @param twoNodes  whether the stations are declared on two nodes
     * @param hopBudget the hop budget of the kouriers the launcher launches
     */
    TriageBench(Path folder, boolean twoNodes, long hopBudget) throws Exception {
        this.hopBudget = hopBudget;
        mail = new LocalMailServer();
        mail.deliver("INBOX", RAW, RECEIVED);
        api = new LocalMessagesApi();
        api.answerTool(KourierTerm.REPLY_NEEDED.termName(), REASON);

        vault = new FileKeyVault(folder.resolve("vault"));
        Map<UUID, List<StationKey>> histories = new LinkedHashMap<>();
        for (UUID station : List.of(MAIL_ADAPTER, SCORING, LANGUAGE, KERNEL, CURATOR, EFFECTOR)) {
            vault.enroll(station);
            histories.put(station, vault.history(station));
        }
        language = LanguageStation.of(vault, LANGUAGE, new ClaudeDispositionModel(api.baseUrl(),
                ClaudeDispositionModel.DEFAULT_MODEL, () -> "dummy-key-for-the-local-stand-in"));

        folderA = folder.resolve("node-a");
        folderB = folder.resolve("node-b");
        locatorA = folderA.resolve(FileKourierNode.DELIVERY_FOLDER).toUri().toString();
        locatorB = twoNodes ? folderB.resolve(FileKourierNode.DELIVERY_FOLDER).toUri().toString() : locatorA;
        Set<UUID> assertOnly = Set.of(KourierTerm.ASSERT_MOVE.id(), KourierTerm.RETRACT_MOVE.id(),
                KourierTerm.REFINE_MOVE.id());
        Set<UUID> curatorMoves = Set.of(KourierTerm.ASSERT_MOVE.id(), KourierTerm.CHALLENGE_MOVE.id(),
                KourierTerm.CONCEDE_MOVE.id(), KourierTerm.RETRACT_MOVE.id());
        String view = "development latest";
        List<StationDeclaration> declarations = List.of(
                new StationDeclaration(MAIL_ADAPTER, KourierTerm.MAIL_ADAPTER_STATION.id(), TOPIC, Set.of(), 1,
                        locatorA, false, view),
                new StationDeclaration(SCORING, KourierTerm.SCORING_STATION.id(), TOPIC, assertOnly, 2,
                        locatorA, false, view),
                new StationDeclaration(LANGUAGE, KourierTerm.LANGUAGE_STATION.id(), TOPIC, assertOnly, 3,
                        locatorB, true, language.coordinateSignature()),
                new StationDeclaration(KERNEL, KourierTerm.KERNEL_STATION.id(), TOPIC, Set.of(), 4,
                        locatorB, false, view),
                new StationDeclaration(CURATOR, KourierTerm.CURATOR_STATION.id(), TOPIC, curatorMoves, 5,
                        locatorB, true, view),
                new StationDeclaration(EFFECTOR, KourierTerm.EFFECTOR_STATION.id(), TOPIC, Set.of(), 6,
                        locatorB, false, view));
        Path registryFile = folder.resolve("stations.registry.pb");
        RegistryFileWriter.write(registryFile, declarations, histories, CURATOR,
                Instant.parse("2026-12-01T00:00:00Z").toEpochMilli());
        registry = new LiveRegistry(registryFile, UUID::equals);
        if (registry.lastLoadError().isPresent()) {
            throw registry.lastLoadError().get();
        }

        policy = new EvreteTurnPolicy(Set.of(CURATOR));
        scoring = ScoringStation.of(vault, SCORING, ScoringHistory.empty());
        kernel = new Kernel(vault.stationKey(KERNEL), policy, registry);
        effector = new EffectorStation(vault.stationKey(EFFECTOR),
                new ImapEffector(new network.ike.kourier.effect.ImapSettings(LocalMailServer.ACCOUNT, "127.0.0.1",
                        mail.port(), network.ike.kourier.effect.ImapSettings.Security.LOOPBACK_PLAINTEXT,
                        LocalMailServer.USER).withEnabled(true), mail.password(),
                        DispositionEffects.conservativeDefault()),
                Set.of(KERNEL));
    }

    /**
     * A launcher that scans the INBOX and launches into a node.
     *
     * @param node the node the kouriers are launched into
     * @return the launcher, to register with the mail adapter's station
     */
    Launcher launcher(FileKourierNode node) {
        MailLaunchStation station = new MailLaunchStation(new ImapMailAdapter(new ImapSettings(
                LocalMailServer.ACCOUNT, "127.0.0.1", mail.port(), ImapSettings.Security.NONE, LocalMailServer.USER,
                List.of("INBOX"), "Sent"), mail.password()), registry, vault.stationKey(MAIL_ADAPTER),
                policy.policy(), hopBudget, node);
        return now -> station.scan(Instant.EPOCH);
    }

    /**
     * A runner with every station of mail triage on node A.
     *
     * @param node node A
     * @return the builder, for a test to add to
     */
    StationRunner.Builder allOn(FileKourierNode node) {
        return StationRunner.on(node, registry)
                .launcher(MAIL_ADAPTER, launcher(node))
                .station(Phase.CONTRIBUTE, scoring)
                .station(Phase.CONTRIBUTE, language)
                .station(Phase.CLOSE, kernel)
                .station(Phase.EFFECT, effector)
                .transport(transport);
    }

    /**
     * The curator's ratification of the language station's recommendation, built as the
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
                .seal(vault.stationKey(CURATOR));
    }

    /**
     * The curator's retraction of every assertion the stations made: one Retract move on each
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
        return builder.seal(vault.stationKey(CURATOR));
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
     * The commits of a kourier that a station wrote, in canonical order.
     *
     * @param commits the kourier's commits
     * @param station the station
     * @return the station's commits
     */
    static List<Commit> by(List<Commit> commits, UUID station) {
        List<Commit> result = new ArrayList<>();
        for (Commit commit : KourierFile.order(commits)) {
            if (commit.author().equals(station)) {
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
