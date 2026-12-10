package network.ike.kourier.golden;

import dev.ikm.tinkar.schema.ConceptChronology;
import dev.ikm.tinkar.schema.ConceptVersion;
import dev.ikm.tinkar.schema.SemanticChronology;
import dev.ikm.tinkar.schema.SemanticVersion;
import dev.ikm.tinkar.schema.StampChronology;
import dev.ikm.tinkar.schema.StampVersion;
import dev.ikm.tinkar.schema.TinkarMsg;
import network.ike.kourier.Commit;
import network.ike.kourier.ContentCrypto;
import network.ike.kourier.CommitBuilder;
import network.ike.kourier.Ids;
import network.ike.kourier.KourierException;
import network.ike.kourier.KourierFile;
import network.ike.kourier.KourierPattern;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.MailKourier;
import network.ike.kourier.RegistryFile;
import network.ike.kourier.StationKey;
import network.ike.kourier.api.MailAdapter.MailFact;
import network.ike.kourier.api.MailAdapter.MailLocation;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Builds the golden test kouriers: one invented mail message, triaged from launch to
 * disposition, saved at three points.
 *
 * <p>Everything is derived from fixed text, so the files come out byte for byte the same on
 * every run. The station keys are derived from seeds written in this file. They are test keys
 * and protect nothing.
 */
public final class GoldenKouriers {

    /** The namespace of the golden stations' UUIDs. */
    public static final UUID NAMESPACE = Ids.t5(Ids.STARTER_SET, "Golden kourier test stations");

    /** The names of the golden stations, in registry order, each with the kind of station it is. */
    private static final Map<String, KourierTerm> STATIONS = stations();

    private static final UUID MODULE = KourierTerm.KOURIER_MODULE.id();
    private static final UUID TOPIC = KourierTerm.MAIL_TRIAGE.id();
    /**
     * The Governing policy of every golden kourier: the turn policy rules the kernel runs, so a
     * replay of a golden kourier checks the real rules.
     */
    public static final UUID POLICY = network.ike.kourier.policy.TurnRules.ID;
    private static final Instant RECEIVED = Instant.parse("2026-12-07T15:32:14Z");
    private static final Instant RATIFIED = Instant.parse("2026-12-07T16:05:00Z");

    private GoldenKouriers() {
    }

    private static Map<String, KourierTerm> stations() {
        Map<String, KourierTerm> stations = new LinkedHashMap<>();
        stations.put("Golden mail adapter", KourierTerm.MAIL_ADAPTER_STATION);
        stations.put("Golden scoring station", KourierTerm.SCORING_STATION);
        stations.put("Golden language station", KourierTerm.LANGUAGE_STATION);
        stations.put("Golden kernel", KourierTerm.KERNEL_STATION);
        stations.put("Golden curator", KourierTerm.CURATOR_STATION);
        return stations;
    }

    /**
     * The UUID of a golden station.
     *
     * @param name the station's name, such as {@code "Golden kernel"}
     * @return the station concept's UUID
     */
    public static UUID station(String name) {
        if (!STATIONS.containsKey(name)) {
            throw new KourierException("No golden station is named " + name);
        }
        return Ids.t5(NAMESPACE, name);
    }

    /**
     * The test key of a golden station.
     *
     * @param name the station's name
     * @return the key, with its private half
     */
    public static StationKey key(String name) {
        return StationKey.testKeyFromSeed(station(name), 1, "golden kourier test key|" + name);
    }

    /**
     * The names that the golden files use beyond the proposed terms: the stations and the turn
     * policy, by UUID.
     *
     * @return the names, by UUID
     */
    public static Map<UUID, String> names() {
        Map<UUID, String> names = new LinkedHashMap<>();
        for (String name : STATIONS.keySet()) {
            names.put(station(name), name);
            names.put(key(name).keySemantic(), name + " key 1");
        }
        names.put(POLICY, "Kourier Evrete turn policy rules, version 0");
        return names;
    }

    /** The grounds text of the golden language station's recommendation, before encryption. */
    public static final String GROUNDS = "The message asks the owner to confirm an agenda before Thursday.";

    /**
     * The invented message that every golden kourier is about.
     *
     * @return the message as a mail adapter would report it
     */
    public static MailFact message() {
        byte[] content = String.join("\r\n",
                "Authentication-Results: mx.example.net; dkim=pass header.d=example.org;"
                        + " spf=pass smtp.mailfrom=example.org; dmarc=pass header.from=example.org",
                "Message-ID: <20261207153210.4f2a@mail.example.org>",
                "Date: Mon, 07 Dec 2026 15:32:10 +0000",
                "From: Dana Example <dana@example.org>",
                "Reply-To: dana@example.org",
                "To: Owner Example <owner@example.net>",
                "Subject: Draft agenda for Thursday, can you confirm?",
                "MIME-Version: 1.0",
                "Content-Type: text/plain; charset=utf-8",
                "",
                "Hello,",
                "",
                "The draft agenda for Thursday's review is below. Can you confirm the order",
                "before Thursday morning, or tell me what to move?",
                "",
                "1. Open items from last week",
                "2. Schedule for the next release",
                "3. Any other business",
                "",
                "Thanks,",
                "Dana",
                "").getBytes(StandardCharsets.UTF_8);
        return new MailFact(
                "20261207153210.4f2a@mail.example.org",
                "Draft agenda for Thursday, can you confirm?",
                "Dana Example <dana@example.org>",
                "Owner Example <owner@example.net>",
                "",
                Instant.parse("2026-12-07T15:32:10Z"),
                RECEIVED,
                "",
                "mx.example.net; dkim=pass header.d=example.org; spf=pass smtp.mailfrom=example.org;"
                        + " dmarc=pass header.from=example.org",
                "",
                "",
                "Reply-To: dana@example.org",
                content.length,
                Ids.digest("SHA-256").digest(content),
                content,
                new MailLocation("example-imap", KourierTerm.IMAP_STORE.id(), "INBOX", 1700000001L, 48213L, ""),
                false,
                "");
    }

    /**
     * The fresh kourier: the launch commit alone, with one outstanding request.
     *
     * @return one commit
     */
    public static List<Commit> fresh() {
        return settled().subList(0, 1);
    }

    /**
     * The kourier in the middle of its first round: the launch commit and two station bundles
     * written side by side, not yet joined. It has two heads.
     *
     * @return three commits
     */
    public static List<Commit> midRound() {
        return settled().subList(0, 3);
    }

    /**
     * The settled kourier: launch, two station bundles, the close of round one, the curator's
     * ratification, and the close of round two with the disposition and the satisfied request.
     *
     * @return six commits, in canonical order
     */
    public static List<Commit> settled() {
        UUID scoring = station("Golden scoring station");
        UUID language = station("Golden language station");
        UUID kernel = station("Golden kernel");
        UUID curator = station("Golden curator");
        UUID choose = KourierTerm.CHOOSE_DISPOSITION.id();
        UUID selection = KourierTerm.CONCEPT_SELECTION.id();
        UUID noGround = KourierTerm.GROUND_NOT_APPLICABLE.id();
        UUID assertMove = KourierTerm.ASSERT_MOVE.id();
        UUID concede = KourierTerm.CONCEDE_MOVE.id();
        UUID archive = KourierTerm.ARCHIVE_MAIL.id();
        UUID reply = KourierTerm.REPLY_NEEDED.id();
        long t0 = RECEIVED.toEpochMilli();

        Commit launch = MailKourier.launch(message(), POLICY, 16L, key("Golden mail adapter"),
                RegistryFile.read(registry(), UUID::equals).readersFor(TOPIC),
                StationKey.testRandom("golden kourier content|" + message().messageIdentifier()));
        UUID kourier = launch.kourier();
        UUID cipher = KourierTerm.AES_256_GCM_CIPHER.id();
        byte[] noGrounds = new byte[0];

        UUID archiveRec = MailKourier.recommendationId(kourier, scoring, kourier, assertMove, choose, archive);
        Commit scored = new CommitBuilder(kourier, scoring, MODULE, t0 + 1, List.of(launch))
                .semantic(archiveRec, KourierPattern.RECOMMENDATION, kourier,
                        assertMove, choose, selection, archive, noGround, cipher, noGrounds,
                        List.of(launch.id()), List.of())
                .semantic(MailKourier.scoreId(archiveRec, scoring, KourierTerm.CALIBRATED_PROBABILITY.id()),
                        KourierPattern.RECOMMENDATION_SCORE, archiveRec,
                        KourierTerm.CALIBRATED_PROBABILITY.id(), 0.41f, 0L)
                .seal(key("Golden scoring station"));

        UUID replyRec = MailKourier.recommendationId(kourier, language, kourier, assertMove, choose, reply);
        byte[] contentKey = MailKourier.contentKey(List.of(launch), key("Golden language station"));
        Commit read = new CommitBuilder(kourier, language, MODULE, t0 + 1, List.of(launch))
                .semantic(replyRec, KourierPattern.RECOMMENDATION, kourier,
                        assertMove, choose, selection, reply, noGround, cipher,
                        ContentCrypto.encryptText(contentKey, kourier, replyRec, GROUNDS),
                        List.of(launch.id()), List.of())
                .seal(key("Golden language station"));

        List<Commit> bundles = KourierFile.order(List.of(launch, scored, read)).subList(1, 3);
        Commit roundOne = new CommitBuilder(kourier, kernel, MODULE, t0 + 2, bundles)
                .semantic(MailKourier.roundCloseId(kourier, 1), KourierPattern.ROUND_CLOSE, kourier,
                        1L, List.of(bundles.get(0).id(), bundles.get(1).id()), List.of(),
                        KourierTerm.SURFACE_TO_CURATOR.id())
                .seal(key("Golden kernel"));

        UUID ratification = MailKourier.recommendationId(kourier, curator, replyRec, concede, choose, reply);
        Commit ratified = new CommitBuilder(kourier, curator, MODULE, RATIFIED.toEpochMilli(), List.of(roundOne))
                .semantic(ratification, KourierPattern.RECOMMENDATION, replyRec,
                        concede, choose, selection, reply, noGround, cipher, noGrounds,
                        List.of(roundOne.id()), List.of())
                .seal(key("Golden curator"));

        UUID request = MailKourier.requestId(kourier, TOPIC);
        UUID performance = MailKourier.performanceId(request);
        Commit roundTwo = new CommitBuilder(kourier, kernel, MODULE, RATIFIED.toEpochMilli() + 1, List.of(ratified))
                .semantic(MailKourier.roundCloseId(kourier, 2), KourierPattern.ROUND_CLOSE, kourier,
                        2L, List.of(ratified.id()), List.of(), KourierTerm.SETTLE_THREAD.id())
                .semantic(MailKourier.singleton(kourier, "disposition"), KourierPattern.KOURIER_DISPOSITION, kourier,
                        KourierTerm.THREAD_SETTLED.id(), reply, List.of(replyRec, ratification))
                .semantic(request, KourierPattern.KOURIER_REQUEST, kourier,
                        TOPIC, MailKourier.requestTree(request, TOPIC), KourierTerm.REQUEST_SATISFIED.id(), "")
                .semantic(performance, KourierPattern.KOURIER_PERFORMANCE, request,
                        MailKourier.performanceTree(performance, TOPIC, reply))
                .seal(key("Golden kernel"));

        return KourierFile.order(List.of(launch, scored, read, roundOne, ratified, roundTwo));
    }

    /**
     * The golden station registry: for each station its concept, its key and its capability with
     * its kind,
     * written with one STAMP by the curator.
     *
     * @return the bytes of the registry file
     */
    public static byte[] registry() {
        UUID author = station("Golden curator");
        long time = Instant.parse("2026-12-01T00:00:00Z").toEpochMilli();
        UUID stampId = Ids.stamp(Ids.ACTIVE_STATE, time, author, MODULE, Ids.DEVELOPMENT_PATH);
        List<TinkarMsg> messages = new ArrayList<>();
        messages.add(TinkarMsg.newBuilder().setStampChronology(StampChronology.newBuilder()
                .setPublicId(Ids.pb(stampId))
                .setFirstStampVersion(StampVersion.newBuilder()
                        .setStatusPublicId(Ids.pb(Ids.ACTIVE_STATE))
                        .setAuthorPublicId(Ids.pb(author))
                        .setModulePublicId(Ids.pb(MODULE))
                        .setPathPublicId(Ids.pb(Ids.DEVELOPMENT_PATH))
                        .setTime(time))).build());
        Set<UUID> assertOnly = Set.of(KourierTerm.ASSERT_MOVE.id(), KourierTerm.RETRACT_MOVE.id(),
                KourierTerm.REFINE_MOVE.id());
        Set<UUID> curatorMoves = Set.of(KourierTerm.ASSERT_MOVE.id(), KourierTerm.CHALLENGE_MOVE.id(),
                KourierTerm.CONCEDE_MOVE.id(), KourierTerm.RETRACT_MOVE.id());
        long priority = 0;
        for (String name : STATIONS.keySet()) {
            priority++;
            UUID station = station(name);
            StationKey key = key(name);
            messages.add(TinkarMsg.newBuilder().setConceptChronology(ConceptChronology.newBuilder()
                    .setPublicId(Ids.pb(station))
                    .addConceptVersions(ConceptVersion.newBuilder()
                            .setStampChronologyPublicId(Ids.pb(stampId)))).build());
            messages.add(semantic(stampId, key.keySemantic(), KourierPattern.STATION_KEY, station,
                    KourierTerm.ED25519_SIGNATURE.id(), key.publicKey(),
                    KourierTerm.X25519_KEY_AGREEMENT.id(), key.encryptionPublicKey(), List.of()));
            Set<UUID> moves = switch (STATIONS.get(name)) {
                case SCORING_STATION, LANGUAGE_STATION -> assertOnly;
                case CURATOR_STATION -> curatorMoves;
                default -> Set.of();
            };
            String folder = name.toLowerCase().replace(' ', '-');
            messages.add(semantic(stampId, Ids.t5(station, "station-capability|" + TOPIC),
                    KourierPattern.STATION_CAPABILITY, station,
                    STATIONS.get(name).id(), TOPIC, moves, priority,
                    "file:/var/kourier/" + folder + "/in",
                    STATIONS.get(name) == KourierTerm.LANGUAGE_STATION
                            || STATIONS.get(name) == KourierTerm.CURATOR_STATION,
                    "development latest"));
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            for (TinkarMsg message : messages) {
                message.writeDelimitedTo(out);
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return out.toByteArray();
    }

    private static TinkarMsg semantic(UUID stampId, UUID id, KourierPattern pattern, UUID referencedComponent,
                                      Object... values) {
        SemanticVersion.Builder version = SemanticVersion.newBuilder()
                .setStampChronologyPublicId(Ids.pb(stampId));
        for (int i = 0; i < values.length; i++) {
            version.addFields(CommitBuilder.field(pattern.fields().get(i).type(), values[i]));
        }
        return TinkarMsg.newBuilder().setSemanticChronology(SemanticChronology.newBuilder()
                .setPublicId(Ids.pb(id))
                .setReferencedComponentPublicId(Ids.pb(referencedComponent))
                .setPatternForSemanticPublicId(Ids.pb(pattern.id()))
                .addSemanticVersions(version)).build();
    }

    /**
     * The golden files, by file name: three kouriers and the registry as protobuf, each with a
     * readable dump.
     *
     * @return the files' bytes, by name
     */
    public static Map<String, byte[]> files() {
        Map<UUID, String> names = names();
        Map<String, byte[]> files = new LinkedHashMap<>();
        Map<String, List<Commit>> kouriers = new LinkedHashMap<>();
        kouriers.put("mail-fresh", fresh());
        kouriers.put("mail-mid-round", midRound());
        kouriers.put("mail-settled", settled());
        for (Map.Entry<String, List<Commit>> kourier : kouriers.entrySet()) {
            files.put(kourier.getKey() + ".kourier.pb", KourierFile.bytes(kourier.getValue()));
            files.put(kourier.getKey() + ".dump.txt",
                    KourierDump.kourier(kourier.getValue(), names).getBytes(StandardCharsets.UTF_8));
        }
        byte[] registry = registry();
        files.put("stations.registry.pb", registry);
        files.put("stations.registry.dump.txt",
                KourierDump.messages(registry, names).getBytes(StandardCharsets.UTF_8));
        return files;
    }

    /**
     * Writes the golden files and the proposal tables.
     *
     * @param args the golden folder, then the file for the proposal tables
     * @throws IOException if a file cannot be written
     */
    public static void main(String[] args) throws IOException {
        Path folder = Path.of(args[0]);
        Files.createDirectories(folder);
        for (Map.Entry<String, byte[]> file : files().entrySet()) {
            Files.write(folder.resolve(file.getKey()), file.getValue());
        }
        Files.writeString(Path.of(args[1]), ProposalTables.asciidoc());
    }
}
