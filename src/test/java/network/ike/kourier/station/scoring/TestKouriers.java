package network.ike.kourier.station.scoring;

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
import network.ike.kourier.api.MailAdapter.MailLocation;
import network.ike.kourier.golden.GoldenKouriers;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Mail triage kouriers for the scoring tests, built the way {@link GoldenKouriers} builds the
 * golden ones and signed with the golden test keys, with other Message-IDs, senders, lists and
 * dispositions.
 */
final class TestKouriers {

    private static final UUID MODULE = KourierTerm.KOURIER_MODULE.id();
    private static final UUID TOPIC = KourierTerm.MAIL_TRIAGE.id();
    private static final UUID POLICY = Ids.t5(GoldenKouriers.NAMESPACE, "Golden turn policy rules");
    private static final UUID ASSERT = KourierTerm.ASSERT_MOVE.id();
    private static final UUID CHOOSE = KourierTerm.CHOOSE_DISPOSITION.id();
    private static final UUID SELECTION = KourierTerm.CONCEPT_SELECTION.id();
    private static final UUID NO_GROUND = KourierTerm.GROUND_NOT_APPLICABLE.id();
    private static final UUID CIPHER = KourierTerm.AES_256_GCM_CIPHER.id();
    private static final Instant RECEIVED = Instant.parse("2026-11-02T09:00:00Z");

    private TestKouriers() {
    }

    /** The golden registry as committed, which names the keys every test kourier is signed with. */
    static RegistryFile registry() {
        try {
            return RegistryFile.read(Files.readAllBytes(Path.of("golden", "stations.registry.pb")), UUID::equals);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The launch commit of a kourier for an invented message. */
    static Commit launch(String messageIdentifier, String sender, String listIdentifier, boolean ownerReplied) {
        byte[] content = ("Message-ID: <" + messageIdentifier + ">\r\nFrom: " + sender + "\r\n\r\nA test message.\r\n")
                .getBytes(StandardCharsets.UTF_8);
        MailFact fact = new MailFact(messageIdentifier, "A test subject", sender, "Owner Example <owner@example.net>",
                "", RECEIVED.minusSeconds(4), RECEIVED, listIdentifier, "", "", "", "", content.length,
                Ids.digest("SHA-256").digest(content), content,
                new MailLocation("example-imap", KourierTerm.IMAP_STORE.id(), "INBOX", 1700000001L, 1L, ""),
                ownerReplied, ownerReplied ? "reply." + messageIdentifier : "");
        return MailKourier.launch(fact, POLICY, 16L, GoldenKouriers.key("Golden mail adapter"),
                registry().readersFor(TOPIC), StationKey.testRandom("scoring test content|" + messageIdentifier));
    }

    /** A kourier with its launch commit and the language station's assertion of a disposition. */
    static List<Commit> asserted(Commit launch, KourierTerm disposition) {
        return KourierFile.order(List.of(launch, languageAssertion(launch, disposition)));
    }

    /** The language station's assertion of a disposition, written after the launch commit. */
    static Commit languageAssertion(Commit launch, KourierTerm disposition) {
        UUID kourier = launch.kourier();
        UUID language = GoldenKouriers.station("Golden language station");
        return new CommitBuilder(kourier, language, MODULE, launch.time() + 1, List.of(launch))
                .semantic(recommendation(kourier, language, disposition), KourierPattern.RECOMMENDATION, kourier,
                        ASSERT, CHOOSE, SELECTION, disposition.id(), NO_GROUND, CIPHER, new byte[0],
                        List.of(launch.id()), List.of())
                .seal(GoldenKouriers.key("Golden language station"));
    }

    /** The UUID of a station's assertion of a disposition on a kourier. */
    static UUID recommendation(UUID kourier, UUID station, KourierTerm disposition) {
        return MailKourier.recommendationId(kourier, station, kourier, ASSERT, CHOOSE, disposition.id());
    }

    /**
     * A settled kourier: launch, the language station's assertion, the close of round one, the
     * curator's ratification, and the close of round two with the disposition.
     */
    static List<Commit> settled(String messageIdentifier, String sender, String listIdentifier,
                                KourierTerm disposition, boolean ownerReplied) {
        Commit launch = launch(messageIdentifier, sender, listIdentifier, ownerReplied);
        UUID kourier = launch.kourier();
        UUID kernel = GoldenKouriers.station("Golden kernel");
        UUID curator = GoldenKouriers.station("Golden curator");
        UUID assertion = recommendation(kourier, GoldenKouriers.station("Golden language station"), disposition);
        Commit read = languageAssertion(launch, disposition);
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
        Commit roundTwo = new CommitBuilder(kourier, kernel, MODULE, ratified.time() + 1, List.of(ratified))
                .semantic(MailKourier.roundCloseId(kourier, 2), KourierPattern.ROUND_CLOSE, kourier,
                        2L, List.of(ratified.id()), List.of(), KourierTerm.SETTLE_THREAD.id())
                .semantic(MailKourier.singleton(kourier, "disposition"), KourierPattern.KOURIER_DISPOSITION, kourier,
                        KourierTerm.THREAD_SETTLED.id(), disposition.id(), List.of(assertion, ratification))
                .semantic(request, KourierPattern.KOURIER_REQUEST, kourier,
                        TOPIC, MailKourier.requestTree(request, TOPIC), KourierTerm.REQUEST_SATISFIED.id(), "")
                .semantic(performance, KourierPattern.KOURIER_PERFORMANCE, request,
                        MailKourier.performanceTree(performance, TOPIC, disposition.id()))
                .seal(GoldenKouriers.key("Golden kernel"));
        return KourierFile.order(List.of(launch, read, roundOne, ratified, roundTwo));
    }

    /** A kourier's commits with one more commit, in canonical order. */
    static List<Commit> with(List<Commit> commits, Commit added) {
        List<Commit> all = new ArrayList<>(commits);
        all.add(added);
        return KourierFile.order(all);
    }
}
