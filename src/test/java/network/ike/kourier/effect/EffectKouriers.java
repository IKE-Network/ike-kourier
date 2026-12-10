package network.ike.kourier.effect;

import network.ike.kourier.Commit;
import network.ike.kourier.CommitBuilder;
import network.ike.kourier.Ids;
import network.ike.kourier.KourierFile;
import network.ike.kourier.KourierPattern;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.MailKourier;
import network.ike.kourier.RegistryFile;
import network.ike.kourier.StationKey;
import network.ike.kourier.api.MailAdapter.MailFact;
import network.ike.kourier.golden.GoldenKouriers;
import network.ike.kourier.registry.RegistryFileWriter;
import network.ike.kourier.registry.StationDeclaration;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Settled mail triage kouriers for the effector tests, built the way
 * {@link GoldenKouriers#settled()} builds the golden one and signed with the golden test keys,
 * about messages placed in the test server; and the registry that verifies them with the
 * effector station's commit.
 */
final class EffectKouriers {

    /** The effector station of the tests. */
    static final UUID EFFECTOR = Ids.t5(GoldenKouriers.NAMESPACE, "Effector test station");

    /** The effector station's test key. It protects nothing. */
    static final StationKey EFFECTOR_KEY = StationKey.testKeyFromSeed(EFFECTOR, 1, "effector test key");

    /** The golden kernel, the station whose dispositions the effector station acts on. */
    static final UUID KERNEL = GoldenKouriers.station("Golden kernel");

    private static final UUID MODULE = KourierTerm.KOURIER_MODULE.id();
    private static final UUID TOPIC = KourierTerm.MAIL_TRIAGE.id();
    private static final UUID POLICY = Ids.t5(GoldenKouriers.NAMESPACE, "Golden turn policy rules");
    private static final UUID ASSERT = KourierTerm.ASSERT_MOVE.id();
    private static final UUID CHOOSE = KourierTerm.CHOOSE_DISPOSITION.id();
    private static final UUID SELECTION = KourierTerm.CONCEPT_SELECTION.id();
    private static final UUID NO_GROUND = KourierTerm.GROUND_NOT_APPLICABLE.id();
    private static final UUID CIPHER = KourierTerm.AES_256_GCM_CIPHER.id();

    private EffectKouriers() {
    }

    /**
     * The golden registry as committed, followed by the effector station's concept, Station key
     * and Station capability as the registry writer writes them.
     */
    static RegistryFile registry() {
        StationDeclaration effector = new StationDeclaration(EFFECTOR, KourierTerm.EFFECTOR_STATION.id(), TOPIC,
                Set.of(), 6L, "file:/var/kourier/effector-test-station/in", false, "development latest");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try {
            bytes.write(Files.readAllBytes(Path.of("golden", "stations.registry.pb")));
            bytes.write(RegistryFileWriter.bytes(List.of(effector), Map.of(EFFECTOR, List.of(EFFECTOR_KEY)),
                    GoldenKouriers.station("Golden curator"), Instant.parse("2026-12-08T00:00:00Z").toEpochMilli()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return RegistryFile.read(bytes.toByteArray(), UUID::equals);
    }

    /**
     * A kourier whose dialog ended: launch, the language station's assertion, the close of round
     * one, the curator's ratification, and the close of round two with a Kourier disposition.
     *
     * @param fact        the message, with its location in the test server
     * @param disposition the Chosen disposition
     * @param outcome     the Thread outcome
     * @param settler     the name of the golden station that writes the second Round close and
     *                    the disposition
     * @return five commits, in canonical order
     */
    static List<Commit> ended(MailFact fact, KourierTerm disposition, KourierTerm outcome, String settler) {
        return ended(fact, disposition, outcome, settler, 16L);
    }

    /** The same kourier with a hop budget of the caller's choosing. It has four commits after launch. */
    static List<Commit> ended(MailFact fact, KourierTerm disposition, KourierTerm outcome, String settler,
                              long hopBudget) {
        Commit launch = MailKourier.launch(fact, POLICY, hopBudget, GoldenKouriers.key("Golden mail adapter"),
                registry().readersFor(TOPIC),
                StationKey.testRandom("effector test content|" + fact.messageIdentifier()));
        UUID kourier = launch.kourier();
        UUID kernel = KERNEL;
        UUID curator = GoldenKouriers.station("Golden curator");
        UUID language = GoldenKouriers.station("Golden language station");
        UUID assertion = MailKourier.recommendationId(kourier, language, kourier, ASSERT, CHOOSE, disposition.id());
        Commit read = new CommitBuilder(kourier, language, MODULE, launch.time() + 1, List.of(launch))
                .semantic(assertion, KourierPattern.RECOMMENDATION, kourier,
                        ASSERT, CHOOSE, SELECTION, disposition.id(), NO_GROUND, CIPHER, new byte[0],
                        List.of(launch.id()), List.of())
                .seal(GoldenKouriers.key("Golden language station"));
        Commit roundOne = new CommitBuilder(kourier, kernel, MODULE, read.time() + 1, List.of(read))
                .semantic(MailKourier.roundCloseId(kourier, 1), KourierPattern.ROUND_CLOSE, kourier,
                        1L, List.of(read.id()), List.of(), KourierTerm.SURFACE_TO_CURATOR.id())
                .seal(GoldenKouriers.key("Golden kernel"));
        UUID ratification = MailKourier.recommendationId(kourier, curator, assertion,
                KourierTerm.CONCEDE_MOVE.id(), CHOOSE, disposition.id());
        Commit ratified = new CommitBuilder(kourier, curator, MODULE, roundOne.time() + 60_000, List.of(roundOne))
                .semantic(ratification, KourierPattern.RECOMMENDATION, assertion,
                        KourierTerm.CONCEDE_MOVE.id(), CHOOSE, SELECTION, disposition.id(), NO_GROUND, CIPHER,
                        new byte[0], List.of(roundOne.id()), List.of())
                .seal(GoldenKouriers.key("Golden curator"));
        UUID request = MailKourier.requestId(kourier, TOPIC);
        UUID performance = MailKourier.performanceId(request);
        Commit roundTwo = new CommitBuilder(kourier, GoldenKouriers.station(settler), MODULE, ratified.time() + 1,
                List.of(ratified))
                .semantic(MailKourier.roundCloseId(kourier, 2), KourierPattern.ROUND_CLOSE, kourier,
                        2L, List.of(ratified.id()), List.of(), KourierTerm.SETTLE_THREAD.id())
                .semantic(MailKourier.singleton(kourier, "disposition"), KourierPattern.KOURIER_DISPOSITION, kourier,
                        outcome.id(), disposition.id(), List.of(assertion, ratification))
                .semantic(request, KourierPattern.KOURIER_REQUEST, kourier,
                        TOPIC, MailKourier.requestTree(request, TOPIC), KourierTerm.REQUEST_SATISFIED.id(), "")
                .semantic(performance, KourierPattern.KOURIER_PERFORMANCE, request,
                        MailKourier.performanceTree(performance, TOPIC, disposition.id()))
                .seal(GoldenKouriers.key(settler));
        return KourierFile.order(List.of(launch, read, roundOne, ratified, roundTwo));
    }

    /** A kourier the golden kernel settled on a disposition. */
    static List<Commit> settled(MailFact fact, KourierTerm disposition) {
        return ended(fact, disposition, KourierTerm.THREAD_SETTLED, "Golden kernel");
    }

    /** A kourier's commits with one more commit, in canonical order. */
    static List<Commit> with(List<Commit> commits, Commit added) {
        List<Commit> all = new ArrayList<>(commits);
        all.add(added);
        return KourierFile.order(all);
    }
}
