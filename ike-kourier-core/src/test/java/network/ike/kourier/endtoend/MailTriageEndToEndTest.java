package network.ike.kourier.endtoend;

import network.ike.kourier.Commit;
import network.ike.kourier.CommitBuilder;
import network.ike.kourier.Ids;
import network.ike.kourier.KourierException;
import network.ike.kourier.KourierFile;
import network.ike.kourier.KourierPattern;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.KourierView;
import network.ike.kourier.MailKourier;
import network.ike.kourier.ServiceKey;
import network.ike.kourier.api.KourierStation.Receipt;
import network.ike.kourier.api.ReplayHarness.Difference;
import network.ike.kourier.api.Service;
import network.ike.kourier.effect.DispositionEffects;
import network.ike.kourier.effect.EffectorService;
import network.ike.kourier.effect.ImapEffector;
import network.ike.kourier.effect.MailEffector;
import network.ike.kourier.kernel.Kernel;
import network.ike.kourier.kernel.Round;
import network.ike.kourier.keys.FileKeyVault;
import network.ike.kourier.mail.imap.ImapMailAdapter;
import network.ike.kourier.mail.imap.ImapSettings;
import network.ike.kourier.mail.imap.MailLaunchService;
import network.ike.kourier.station.file.FileKourierStation;
import network.ike.kourier.policy.EvreteTurnPolicy;
import network.ike.kourier.registry.LiveRegistry;
import network.ike.kourier.registry.RegistryFileWriter;
import network.ike.kourier.registry.ServiceDeclaration;
import network.ike.kourier.replay.KourierReplay;
import network.ike.kourier.service.language.ClaudeDispositionModel;
import network.ike.kourier.service.language.LanguageService;
import network.ike.kourier.service.scoring.ScoringHistory;
import network.ike.kourier.service.scoring.ScoringService;
import network.ike.kourier.transport.FileKourierTransport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * One invented mail message carried from an IMAP server inside the test to a recorded effect,
 * through every built piece: the IMAP mail adapter and its launching service, the key vault,
 * the registry file writer and the live registry, the file transport and the file station, the
 * scoring service, the language service over a local stand-in for the Claude Messages API, the
 * Evrete turn policy, the kernel, the IMAP effector and its service, and the replay harness.
 *
 * <p>Nothing leaves this machine: the IMAP server and the API stand-in listen on 127.0.0.1,
 * there is no SMTP server, and the API key is a dummy string. The keys are generated for the
 * run in a vault under the test's temporary folder.
 */
class MailTriageEndToEndTest {

    private static final UUID NAMESPACE = Ids.t5(Ids.STARTER_SET, "End-to-end mail triage test services");
    private static final UUID MAIL_ADAPTER = Ids.t5(NAMESPACE, "Test mail adapter");
    private static final UUID SCORING = Ids.t5(NAMESPACE, "Test scoring service");
    private static final UUID LANGUAGE = Ids.t5(NAMESPACE, "Test language service");
    private static final UUID KERNEL = Ids.t5(NAMESPACE, "Test kernel");
    private static final UUID CURATOR = Ids.t5(NAMESPACE, "Test curator");
    private static final UUID EFFECTOR = Ids.t5(NAMESPACE, "Test effector");

    private static final UUID TOPIC = KourierTerm.MAIL_TRIAGE.id();
    private static final UUID MODULE = KourierTerm.KOURIER_MODULE.id();
    private static final long HOP_BUDGET = 16L;

    private static final Instant RECEIVED = Instant.parse("2026-12-08T10:00:00Z");
    private static final String MESSAGE_IDENTIFIER = "venue-7731@mail.example.org";
    private static final String BODY_ONE = "Please confirm that the lakeside room is held for the ninth of March.";
    private static final String BODY_TWO = "I will release the booking on Friday if I hear nothing from you.";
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
            BODY_ONE,
            BODY_TWO,
            "",
            "Robin") + "\r\n").getBytes(StandardCharsets.UTF_8);

    @TempDir
    Path folder;

    private LocalMailServer mail;
    private LocalMessagesApi api;
    private EvreteTurnPolicy policy;

    private FileKeyVault vault;
    private LiveRegistry registry;
    private FileKourierStation station;
    private FileKourierTransport transport;
    private String stationLocator;

    private MailLaunchService launcher;
    private ScoringService scoring;
    private LanguageService language;
    private Kernel kernel;
    private EffectorService effector;

    /** Starts the two local servers, and builds the vault, the registry, the station and the services. */
    @BeforeEach
    void start() throws Exception {
        // Step 1. The servers.
        mail = new LocalMailServer();
        mail.deliver("INBOX", RAW, RECEIVED);
        api = new LocalMessagesApi();
        api.answerTool(KourierTerm.REPLY_NEEDED.termName(), REASON);

        // Step 1. Freshly generated keys for six services, in a vault outside any synced folder.
        vault = new FileKeyVault(folder.resolve("vault"));
        Map<UUID, List<ServiceKey>> histories = new LinkedHashMap<>();
        for (UUID service : List.of(MAIL_ADAPTER, SCORING, LANGUAGE, KERNEL, CURATOR, EFFECTOR)) {
            vault.enroll(service);
            histories.put(service, vault.history(service));
        }

        // Step 1. The registry file, declared as the golden registry declares its services, with
        // the effector added so that its commits verify.
        ClaudeDispositionModel model = model();
        language = LanguageService.of(vault, LANGUAGE, model);
        stationLocator = folder.resolve("station").resolve(FileKourierStation.DELIVERY_FOLDER).toUri().toString();
        Set<UUID> assertOnly = Set.of(KourierTerm.ASSERT_MOVE.id(), KourierTerm.RETRACT_MOVE.id(),
                KourierTerm.REFINE_MOVE.id());
        Set<UUID> curatorMoves = Set.of(KourierTerm.ASSERT_MOVE.id(), KourierTerm.CHALLENGE_MOVE.id(),
                KourierTerm.CONCEDE_MOVE.id(), KourierTerm.RETRACT_MOVE.id());
        String view = "development latest";
        List<ServiceDeclaration> declarations = List.of(
                new ServiceDeclaration(MAIL_ADAPTER, KourierTerm.MAIL_ADAPTER_SERVICE.id(), TOPIC, Set.of(), 1,
                        stationLocator, false, view),
                new ServiceDeclaration(SCORING, KourierTerm.SCORING_SERVICE.id(), TOPIC, assertOnly, 2,
                        stationLocator, false, view),
                new ServiceDeclaration(LANGUAGE, KourierTerm.LANGUAGE_SERVICE.id(), TOPIC, assertOnly, 3,
                        stationLocator, true, language.coordinateSignature()),
                new ServiceDeclaration(KERNEL, KourierTerm.KERNEL_SERVICE.id(), TOPIC, Set.of(), 4,
                        stationLocator, false, view),
                new ServiceDeclaration(CURATOR, KourierTerm.CURATOR_SERVICE.id(), TOPIC, curatorMoves, 5,
                        stationLocator, true, view),
                new ServiceDeclaration(EFFECTOR, KourierTerm.EFFECTOR_SERVICE.id(), TOPIC, Set.of(), 6,
                        stationLocator, false, view));
        Path registryFile = folder.resolve("services.registry.pb");
        RegistryFileWriter.write(registryFile, declarations, histories, CURATOR,
                Instant.parse("2026-12-01T00:00:00Z").toEpochMilli());
        registry = new LiveRegistry(registryFile, UUID::equals);
        assertEquals(Optional.empty(), registry.lastLoadError());
        assertEquals(6, registry.servicesFor(TOPIC).size());

        // Step 1. One file station, and the services.
        station = FileKourierStation.open(folder.resolve("station"), registry);
        transport = new FileKourierTransport();
        policy = new EvreteTurnPolicy(Set.of(CURATOR));
        launcher = new MailLaunchService(adapter(List.of("INBOX")), registry, vault.serviceKey(MAIL_ADAPTER),
                policy.policy(), HOP_BUDGET, station);
        scoring = ScoringService.of(vault, SCORING, ScoringHistory.empty());
        kernel = new Kernel(vault.serviceKey(KERNEL), policy, registry);
        effector = new EffectorService(vault.serviceKey(EFFECTOR),
                new ImapEffector(new network.ike.kourier.effect.ImapSettings(LocalMailServer.ACCOUNT, "127.0.0.1",
                        mail.port(), network.ike.kourier.effect.ImapSettings.Security.LOOPBACK_PLAINTEXT,
                        LocalMailServer.USER).withEnabled(true), mail.password(),
                        DispositionEffects.conservativeDefault()),
                Set.of(KERNEL));
    }

    /** Stops the servers and the policy's rule service. */
    @AfterEach
    void stop() {
        policy.close();
        api.close();
        mail.close();
    }

    private ClaudeDispositionModel model() {
        return new ClaudeDispositionModel(api.baseUrl(), ClaudeDispositionModel.DEFAULT_MODEL,
                () -> "dummy-key-for-the-local-stand-in");
    }

    private ImapMailAdapter adapter(List<String> folders) {
        return new ImapMailAdapter(new ImapSettings(LocalMailServer.ACCOUNT, "127.0.0.1", mail.port(),
                ImapSettings.Security.NONE, LocalMailServer.USER, folders, "Sent"), mail.password());
    }

    /**
     * Delivers a whole kourier file (rule D1) the way a service on this machine would: the file
     * transport writes it into the station's delivery folder, and the station accepts what it finds
     * there.
     *
     * @param file the commits of the file
     * @return what the station did with the delivery
     */
    private Receipt deliver(List<Commit> file) throws Exception {
        List<Commit> ordered = KourierFile.order(file);
        transport.deliver(stationLocator, ordered.getFirst().kourier(), KourierFile.heads(ordered).getLast().hash(),
                KourierFile.bytes(ordered));
        List<FileKourierStation.Delivered> delivered = station.acceptDelivered();
        assertEquals(1, delivered.size());
        assertEquals("", delivered.getFirst().refusal());
        return delivered.getFirst().receipt().orElseThrow();
    }

    /** Delivers the station's kourier with one more commit, and returns the station's commits after it. */
    private List<Commit> deliverOnto(List<Commit> held, Commit commit) throws Exception {
        assertEquals(Receipt.ACCEPTED, deliver(KourierFile.merge(held, List.of(commit))));
        return station.commits(commit.kourier()).orElseThrow();
    }

    private static List<UUID> uuids(dev.ikm.tinkar.schema.Field idList) {
        List<UUID> ids = new ArrayList<>();
        for (dev.ikm.tinkar.schema.PublicId id : idList.getPublicIds().getPublicIdsList()) {
            ids.add(Ids.uuid(id));
        }
        return ids;
    }

    private static UUID concept(KourierView.Entry entry, KourierPattern pattern, String field) {
        return Ids.uuid(entry.field(pattern, field).getPublicId());
    }

    private static boolean contains(byte[] haystack, byte[] needle) {
        for (int i = 0; i + needle.length <= haystack.length; i++) {
            int j = 0;
            while (j < needle.length && haystack[i + j] == needle[j]) {
                j++;
            }
            if (j == needle.length) {
                return true;
            }
        }
        return false;
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Carries the message from the IMAP server to its Effect records and checks every hand-over
     * on the way, then the whole stored kourier, a replay, a second scan and the hop count.
     */
    @Test
    void aMessageTravelsFromTheMailServerToARecordedEffect() throws Exception {
        UUID kourier = MailKourier.kourierId(MESSAGE_IDENTIFIER);
        ServiceKey curatorKey = vault.serviceKey(CURATOR);
        ServiceKey kernelKey = vault.serviceKey(KERNEL);
        List<LocalMailServer.Held> inboxAtStart = mail.held("INBOX");
        assertEquals(1, inboxAtStart.size());
        assertEquals("", inboxAtStart.getFirst().flags());

        // Step 2. The mail adapter scans and launches one kourier. MailLaunchService.scan hands
        // the launch to the station itself, through KourierStation.accept: it has no transport. The
        // same file then goes through the file transport and the delivery folder, where the station
        // reports it as a duplicate, so both ways into the station are exercised for the launch.
        MailLaunchService.ScanOutcome scan = launcher.scan(Instant.EPOCH);
        assertEquals(List.of(kourier), scan.launched());
        assertEquals(List.of(), scan.relocated());
        assertEquals(List.of(kourier), station.kouriers());
        List<Commit> launched = station.commits(kourier).orElseThrow();
        assertEquals(1, launched.size());
        Commit launch = launched.getFirst();
        assertEquals(MAIL_ADAPTER, launch.author());
        assertEquals(Receipt.DUPLICATE, deliver(launched));
        assertEquals(inboxAtStart, mail.held("INBOX"), "a scan changes nothing in the store");

        // Step 3. The scoring service and the language service each read the launch commit and
        // nothing else, so neither sees the other's bundle. Each bundle is delivered as its own
        // file: the launch commit and the bundle.
        Commit scored = scoring.contribute(launched).orElseThrow();
        Commit read = language.contribute(launched).orElseThrow();
        assertEquals(Optional.empty(), language.lastError());
        assertEquals(List.of(launch.id()), scored.priors());
        assertEquals(List.of(launch.id()), read.priors());
        deliverOnto(launched, scored);
        List<Commit> midRound = deliverOnto(launched, read);
        assertEquals(3, midRound.size());
        assertEquals(2, KourierFile.heads(midRound).size());
        assertEquals(1, api.requests().size());

        // Step 4. The kernel closes round one: both bundles cast, none side-logged, surfaced to
        // the curator.
        Round roundOneJudged = kernel.round(midRound).orElseThrow();
        assertEquals(List.of(), roundOneJudged.sideLogged());
        Commit roundOne = kernel.contribute(midRound).orElseThrow();
        List<Commit> surfaced = deliverOnto(midRound, roundOne);
        KourierView.Entry closeOne = KourierView.of(surfaced).history(MailKourier.roundCloseId(kourier, 1)).getLast();
        assertEquals(KourierTerm.SURFACE_TO_CURATOR.id(),
                concept(closeOne, KourierPattern.ROUND_CLOSE, "Routing decision"));
        assertEquals(Set.of(scored.id(), read.id()),
                new HashSet<>(uuids(closeOne.field(KourierPattern.ROUND_CLOSE, "Cast bundles"))));
        assertEquals(List.of(), uuids(closeOne.field(KourierPattern.ROUND_CLOSE, "Side-logged bundles")));
        assertEquals(List.of(roundOne), KourierFile.heads(surfaced));

        // Step 5. The test stands in for the owner: the curator concedes the language service's
        // recommendation, built as GoldenKouriers.settled() builds its ratification commit.
        UUID assertMove = KourierTerm.ASSERT_MOVE.id();
        UUID concede = KourierTerm.CONCEDE_MOVE.id();
        UUID choose = KourierTerm.CHOOSE_DISPOSITION.id();
        UUID reply = KourierTerm.REPLY_NEEDED.id();
        UUID replyRec = MailKourier.recommendationId(kourier, LANGUAGE, kourier, assertMove, choose, reply);
        assertFalse(KourierView.of(surfaced).history(replyRec).isEmpty(),
                "the language service recommended Reply needed");
        UUID ratification = MailKourier.recommendationId(kourier, CURATOR, replyRec, concede, choose, reply);
        Commit ratified = new CommitBuilder(kourier, CURATOR, MODULE, roundOne.time() + 60_000, List.of(roundOne))
                .semantic(ratification, KourierPattern.RECOMMENDATION, replyRec,
                        concede, choose, KourierTerm.CONCEPT_SELECTION.id(), reply,
                        KourierTerm.GROUND_NOT_APPLICABLE.id(), KourierTerm.AES_256_GCM_CIPHER.id(), new byte[0],
                        List.of(roundOne.id()), List.of())
                .seal(curatorKey);
        List<Commit> conceded = deliverOnto(surfaced, ratified);

        // Step 6. The kernel closes round two and settles the thread.
        Commit roundTwo = kernel.contribute(conceded).orElseThrow();
        List<Commit> settled = deliverOnto(conceded, roundTwo);
        KourierView settledView = KourierView.of(settled);
        KourierView.Entry closeTwo = settledView.history(MailKourier.roundCloseId(kourier, 2)).getLast();
        assertEquals(KourierTerm.SETTLE_THREAD.id(),
                concept(closeTwo, KourierPattern.ROUND_CLOSE, "Routing decision"));
        UUID dispositionId = MailKourier.singleton(kourier, "disposition");
        KourierView.Entry disposition = settledView.history(dispositionId).getLast();
        assertEquals(KourierPattern.KOURIER_DISPOSITION.id(), disposition.patternId());
        assertEquals(KERNEL, disposition.author());
        assertEquals(KourierTerm.THREAD_SETTLED.id(),
                concept(disposition, KourierPattern.KOURIER_DISPOSITION, "Thread outcome"));
        assertEquals(reply, concept(disposition, KourierPattern.KOURIER_DISPOSITION, "Chosen disposition"));
        assertEquals(List.of(replyRec, ratification),
                uuids(disposition.field(KourierPattern.KOURIER_DISPOSITION, "Settled recommendations")));
        UUID request = MailKourier.requestId(kourier, TOPIC);
        assertEquals(KourierTerm.REQUEST_SATISFIED.id(), concept(settledView.history(request).getLast(),
                KourierPattern.KOURIER_REQUEST, "Request state"));
        assertEquals(List.of(), settledView.outstandingRequests());
        List<KourierView.Entry> performance = settledView.history(MailKourier.performanceId(request));
        assertEquals(1, performance.size());
        assertEquals(KourierPattern.KOURIER_PERFORMANCE.id(), performance.getFirst().patternId());
        assertEquals(request, performance.getFirst().referencedComponent());

        // Step 7. The effector service acts once. The checks read the server's own store.
        assertEquals(inboxAtStart, mail.held("INBOX"), "nothing changes in the store before the effector acts");
        Commit effect = effector.contribute(settled).orElseThrow();
        List<Commit> effected = deliverOnto(settled, effect);
        List<LocalMailServer.Held> inbox = mail.held("INBOX");
        assertEquals(1, inbox.size(), "the INBOX holds the one message it held");
        assertEquals(inboxAtStart.getFirst().uid(), inbox.getFirst().uid());
        assertEquals("<" + MESSAGE_IDENTIFIER + ">", inbox.getFirst().messageIdentifier());
        assertEquals("\\Flagged", inbox.getFirst().flags(), "the message is flagged and not marked deleted");
        List<LocalMailServer.Held> drafts = mail.held("Drafts");
        assertEquals(1, drafts.size());
        assertEquals(List.of("robin@example.org"), drafts.getFirst().recipients());
        assertEquals("<" + MESSAGE_IDENTIFIER + ">", drafts.getFirst().inReplyTo());
        assertEquals("\\Draft", drafts.getFirst().flags());
        assertEquals(List.of(), mail.held("Sent"), "nothing was sent");
        assertEquals(List.of(), mail.held("Archive"), "nothing was moved");
        assertFalse(mail.hasSmtp(), "the test server cannot send mail");
        List<KourierView.Entry> records = KourierView.of(effected).latest(KourierPattern.EFFECT_RECORD);
        assertEquals(2, records.size());
        List<UUID> kinds = new ArrayList<>();
        for (int action = 0; action < 2; action++) {
            // The records are read in the order of their actions, which their UUIDs follow from.
            KourierView.Entry record = KourierView.of(effected)
                    .history(EffectorService.effectRecordId(dispositionId, EFFECTOR, action)).getLast();
            assertEquals(KourierPattern.EFFECT_RECORD.id(), record.patternId());
            assertEquals(dispositionId, record.referencedComponent());
            assertEquals(EFFECTOR, record.author());
            assertEquals(MailEffector.ACTION_COMPLETED,
                    concept(record, KourierPattern.EFFECT_RECORD, "Action outcome"),
                    record.field(KourierPattern.EFFECT_RECORD, "Outcome message").getStringValue());
            kinds.add(concept(record, KourierPattern.EFFECT_RECORD, "Effect kind"));
        }
        assertEquals(List.of(KourierTerm.SET_MAIL_FLAG.id(), KourierTerm.CREATE_REPLY_DRAFT.id()), kinds);

        // Step 7. A second run of the effector service finds its Effect records and does nothing.
        assertEquals(Optional.empty(), effector.contribute(effected));
        assertEquals(inbox, mail.held("INBOX"));
        assertEquals(drafts, mail.held("Drafts"));
        assertEquals(List.of(), mail.held("Sent"));
        assertEquals(List.of(), mail.held("Archive"));
        assertEquals(effected, station.commits(kourier).orElseThrow());

        // Step 8. The stored kourier as a whole.
        Path stateFile = station.file(kourier).orElseThrow();
        byte[] stored = Files.readAllBytes(stateFile);
        List<Commit> recorded = KourierFile.read(stored);
        assertEquals(kourier, KourierFile.verify(recorded, registry));
        assertEquals(7, recorded.size());
        assertEquals(List.of(effect), KourierFile.heads(recorded));
        assertFalse(contains(stored, bytes(BODY_ONE)), "the message body is not in the file in the clear");
        assertFalse(contains(stored, bytes(BODY_TWO)), "the message body is not in the file in the clear");
        assertFalse(contains(stored, bytes(REASON)), "the grounds text is not in the file in the clear");
        assertArrayEquals(RAW, MailKourier.messageContent(recorded, curatorKey),
                "the curator reads the message as it was put into the mail server");
        assertEquals(REASON, MailKourier.groundsText(recorded, replyRec, curatorKey));
        assertThrows(KourierException.class, () -> MailKourier.contentKey(recorded, kernelKey));
        assertThrows(KourierException.class, () -> MailKourier.messageContent(recorded, kernelKey));
        assertThrows(KourierException.class, () -> MailKourier.groundsText(recorded, replyRec, kernelKey));
        assertEquals(1, api.requests().size(), "the model was asked once");
        LocalMessagesApi.Received asked = api.requests().getFirst();
        assertEquals("POST", asked.method());
        assertEquals("/v1/messages", asked.path());
        assertTrue(asked.body().contains(BODY_ONE), "the request carried the message text");
        assertTrue(asked.body().contains(BODY_TWO), "the request carried the message text");

        // Step 8. Every commit delivered again, each with the commits it descends from, and then
        // the whole file through the transport: all duplicates, and the state file is untouched.
        for (Commit commit : recorded) {
            List<Commit> again = new ArrayList<>(KourierReplay.shown(recorded, commit));
            again.add(commit);
            assertEquals(Receipt.DUPLICATE, station.accept(KourierFile.bytes(KourierFile.order(again))));
        }
        assertEquals(Receipt.DUPLICATE, deliver(recorded));
        assertEquals(Optional.of(stateFile), station.file(kourier));
        assertArrayEquals(stored, Files.readAllBytes(stateFile));
        assertEquals(List.of(kourier), station.kouriers());

        // Step 9. Replay against the same scoring service and kernel, and a language service made
        // anew over the same local API. The launch commit is taken as recorded. The curator's
        // commit and the effector's are left out: the curator's is a person's decision that no
        // service computes, and a replay never repeats an effect. The harness names both as
        // commits it did not run.
        List<Service> replayServices = List.of(scoring, LanguageService.of(vault, LANGUAGE, model()), kernel);
        KourierReplay replay = new KourierReplay();
        List<Difference> differences = replay.replay(recorded, replayServices);
        assertEquals(List.of(), differences);
        assertEquals(List.of(ratified, effect), replay.unreplayed(recorded, replayServices));
        assertEquals(2, api.requests().size(), "the replayed language service asked the local API again");
        assertEquals(asked.body(), api.requests().getLast().body(), "and asked it the same thing");
        assertEquals(drafts, mail.held("Drafts"), "a replay changes nothing in the store");

        // Point (b). The hop budget is a count of commits after the launch commit.
        assertEquals(6, recorded.size() - 1);
        assertTrue(recorded.size() - 1 < HOP_BUDGET);
        assertFalse(station.isSetAside(kourier));

        // Point (a). A second scan of the INBOX after the effector has flagged the message and
        // saved a draft: nothing is launched and no relocation commit is written, because the
        // message is where the kourier says it is and a flag is not part of a location.
        MailLaunchService.ScanOutcome second = launcher.scan(Instant.EPOCH);
        assertEquals(List.of(), second.launched());
        assertEquals(List.of(), second.relocated());
        assertEquals(List.of(kourier), second.unchanged());
        assertEquals(Optional.empty(), launcher.contribute(effected));
        assertArrayEquals(stored, Files.readAllBytes(stateFile));
        assertEquals(inbox, mail.held("INBOX"));

        // Point (a), when Drafts is a scanned folder. The effector's reply draft carries the Draft
        // flag, and the adapter leaves drafts out of every scan, so the draft gets no kourier of
        // its own and the original message's kourier is untouched.
        assertEquals("\\Draft", drafts.getFirst().flags());
        MailLaunchService wide = new MailLaunchService(adapter(List.of("INBOX", "Drafts")), registry,
                vault.serviceKey(MAIL_ADAPTER), policy.policy(), HOP_BUDGET, station);
        MailLaunchService.ScanOutcome widened = wide.scan(Instant.EPOCH);
        assertEquals(List.of(), widened.launched());
        assertEquals(List.of(), widened.relocated());
        assertEquals(List.of(kourier), widened.unchanged());
        assertEquals(1, station.kouriers().size());
        assertArrayEquals(stored, Files.readAllBytes(stateFile), "the original kourier is as it was");
        assertEquals(drafts, mail.held("Drafts"), "a scan changes nothing in the store");
    }
}
