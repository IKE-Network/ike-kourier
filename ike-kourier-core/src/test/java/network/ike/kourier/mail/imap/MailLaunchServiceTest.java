package network.ike.kourier.mail.imap;

import jakarta.mail.Flags;
import network.ike.kourier.Commit;
import network.ike.kourier.Ids;
import network.ike.kourier.KourierFile;
import network.ike.kourier.KourierPattern;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.KourierView;
import network.ike.kourier.MailKourier;
import network.ike.kourier.RegistryFile;
import network.ike.kourier.golden.GoldenKouriers;
import network.ike.kourier.station.file.FileKourierStation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The launching service over a real IMAP server, a real file station and the golden registry. */
class MailLaunchServiceTest {

    private static final Instant RECEIVED = Instant.parse("2026-12-07T15:32:14Z");
    private static final UUID POLICY = GoldenKouriers.POLICY;
    private static final String SUBJECT = "Quarterly figures for review";
    private static final String UNLISTED_HEADER = "X-Example-Tracking: campaign-7741-unlisted";
    private static final String BODY_ONE = "The numbers we discussed are in the usual place.";
    private static final String BODY_TWO = "Tell me by Friday whether the totals look right.";

    @TempDir
    Path folder;

    private ImapTestServer server;
    private RegistryFile registry;
    private FileKourierStation station;

    @BeforeEach
    void start() {
        server = new ImapTestServer();
        registry = RegistryFile.read(GoldenKouriers.registry(), UUID::equals);
        station = FileKourierStation.open(folder.resolve("station"), registry);
    }

    @AfterEach
    void stop() {
        server.stop();
    }

    @Test
    void aGrantedServiceOpensTheLaunchedKouriersContentAndTheKourierVerifies() throws Exception {
        byte[] raw = figures();
        server.deliver("INBOX", raw, RECEIVED, new Flags());

        MailLaunchService.ScanOutcome outcome = service(List.of("INBOX")).scan(Instant.EPOCH);

        UUID kourier = MailKourier.kourierId("figures-1@mail.example.org");
        assertEquals(List.of(kourier), outcome.launched());
        assertEquals(List.of(), outcome.relocated());
        assertEquals(List.of(kourier), station.kouriers());
        List<Commit> commits = station.commits(kourier).orElseThrow();
        assertEquals(1, commits.size());
        assertEquals(kourier, KourierFile.verify(commits, registry));
        assertEquals(GoldenKouriers.service("Golden mail adapter"), commits.getFirst().author());
        assertEquals(RECEIVED.toEpochMilli(), commits.getFirst().time());
        assertArrayEquals(raw, MailKourier.messageContent(commits, GoldenKouriers.key("Golden language service")));

        KourierPattern p = KourierPattern.MAIL_MESSAGE;
        KourierView.Entry message = KourierView.of(commits).latest(p).getFirst();
        assertArrayEquals(Ids.digest("SHA-256").digest(raw),
                message.field(p, "Message digest").getBytesValue().toByteArray());
        assertEquals(SUBJECT, message.field(p, "Subject line").getStringValue());
        assertEquals(16L, KourierView.of(commits).history(kourier).getLast()
                .field(KourierPattern.KOURIER_ENVELOPE, "Hop budget").getLong().getValue());
        assertEquals(1, KourierView.of(commits).outstandingRequests().size());
    }

    @Test
    void theMessageTextIsNowhereInTheKourierFileInTheClearOutsideTheHeaderFields() throws Exception {
        byte[] raw = figures();
        server.deliver("INBOX", raw, RECEIVED, new Flags());
        service(List.of("INBOX")).scan(Instant.EPOCH);

        UUID kourier = MailKourier.kourierId("figures-1@mail.example.org");
        byte[] file = Files.readAllBytes(station.file(kourier).orElseThrow());

        assertTrue(contains(file, bytes(SUBJECT)), "the subject is a header field in the clear");
        assertTrue(contains(file, bytes("figures-1@mail.example.org")));
        assertFalse(contains(file, bytes(BODY_ONE)));
        assertFalse(contains(file, bytes(BODY_TWO)));
        assertFalse(contains(file, bytes(UNLISTED_HEADER)));
        assertFalse(contains(file, bytes("campaign-7741")));
        assertFalse(contains(file, raw));
        String body = BODY_ONE + "\r\n" + BODY_TWO;
        for (int i = 0; i + 12 <= body.length(); i++) {
            assertFalse(contains(file, bytes(body.substring(i, i + 12))), body.substring(i, i + 12));
        }
    }

    @Test
    void scanningTwiceLaunchesEachKourierOnce() throws Exception {
        server.deliver("INBOX", figures(), RECEIVED, new Flags());
        server.deliver("INBOX", ImapTestServer.message(
                "Message-ID: <other-1@mail.example.org>",
                "From: sender@example.org",
                "Subject: Another message",
                "",
                "Another body."), RECEIVED.plusSeconds(5), new Flags());
        MailLaunchService service = service(List.of("INBOX"));

        MailLaunchService.ScanOutcome first = service.scan(Instant.EPOCH);
        UUID figures = MailKourier.kourierId("figures-1@mail.example.org");
        UUID other = MailKourier.kourierId("other-1@mail.example.org");
        byte[] figuresFile = Files.readAllBytes(station.file(figures).orElseThrow());
        byte[] otherFile = Files.readAllBytes(station.file(other).orElseThrow());

        MailLaunchService.ScanOutcome second = service.scan(Instant.EPOCH);
        MailLaunchService.ScanOutcome third = service(List.of("INBOX")).scan(Instant.EPOCH);

        assertEquals(List.of(figures, other), first.launched());
        assertEquals(List.of(), second.launched());
        assertEquals(List.of(), second.relocated());
        assertEquals(List.of(figures, other), second.unchanged());
        assertEquals(List.of(), third.launched());
        assertEquals(2, station.kouriers().size());
        assertEquals(1, station.commits(figures).orElseThrow().size());
        assertEquals(1, station.commits(other).orElseThrow().size());
        assertArrayEquals(figuresFile, Files.readAllBytes(station.file(figures).orElseThrow()));
        assertArrayEquals(otherFile, Files.readAllBytes(station.file(other).orElseThrow()));
        assertEquals(java.util.Optional.empty(), service.contribute(station.commits(figures).orElseThrow()));
    }

    @Test
    void aMessageWithNoMessageIdLaunchesAKourierNamedByItsDigest() throws Exception {
        byte[] raw = ImapTestServer.message(
                "From: sender@example.org",
                "Subject: No identifier",
                "",
                "This message has no Message-ID header.");
        server.deliver("INBOX", raw, RECEIVED, new Flags());
        MailLaunchService service = service(List.of("INBOX"));

        MailLaunchService.ScanOutcome outcome = service.scan(Instant.EPOCH);
        service.scan(Instant.EPOCH);

        String identifier = "digest:" + HexFormat.of().formatHex(Ids.digest("SHA-256").digest(raw));
        UUID kourier = MailKourier.kourierId(identifier);
        assertEquals(List.of(kourier), outcome.launched());
        assertEquals(List.of(kourier), station.kouriers());
        List<Commit> commits = station.commits(kourier).orElseThrow();
        assertEquals(1, commits.size());
        KourierPattern p = KourierPattern.MAIL_MESSAGE;
        assertEquals(identifier,
                KourierView.of(commits).latest(p).getFirst().field(p, "Message identifier").getStringValue());
        assertArrayEquals(raw, MailKourier.messageContent(commits, GoldenKouriers.key("Golden language service")));
    }

    @Test
    void movingAMessageWritesANewStoreLocationVersionAndNoNewKourier() throws Exception {
        server.createFolder("Archive");
        byte[] raw = figures();
        long uid = server.deliver("INBOX", raw, RECEIVED, new Flags());
        MailLaunchService service = service(List.of("INBOX", "Archive"));
        service.scan(Instant.EPOCH);
        UUID kourier = MailKourier.kourierId("figures-1@mail.example.org");
        Commit launch = station.commits(kourier).orElseThrow().getFirst();

        long movedUid = server.move("INBOX", uid, "Archive");
        MailLaunchService.ScanOutcome moved = service.scan(Instant.EPOCH);
        MailLaunchService.ScanOutcome again = service.scan(Instant.EPOCH);

        assertEquals(List.of(), moved.launched());
        assertEquals(List.of(kourier), moved.relocated());
        assertEquals(List.of(), again.relocated());
        assertEquals(List.of(kourier), again.unchanged());
        assertEquals(List.of(kourier), station.kouriers());
        List<Commit> commits = station.commits(kourier).orElseThrow();
        assertEquals(2, commits.size());
        assertEquals(kourier, KourierFile.verify(commits, registry));
        assertArrayEquals(launch.hash(), commits.getFirst().hash());
        Commit relocation = commits.getLast();
        assertEquals(List.of(launch.id()), relocation.priors());
        assertEquals(launch.time() + 1, relocation.time());
        assertEquals(1, relocation.records().size());

        KourierPattern p = KourierPattern.MAIL_STORE_LOCATION;
        List<KourierView.Entry> versions = KourierView.of(commits)
                .history(MailKourier.singleton(kourier, "mail-store-location"));
        assertEquals(2, versions.size());
        assertEquals("INBOX", versions.getFirst().field(p, "Mail folder").getStringValue());
        assertEquals(uid, versions.getFirst().field(p, "Message number in folder").getLong().getValue());
        KourierView.Entry now = versions.getLast();
        assertEquals(ImapTestServer.ACCOUNT, now.field(p, "Mail account").getStringValue());
        assertEquals(KourierTerm.IMAP_STORE.id(), Ids.uuid(now.field(p, "Mail store kind").getPublicId()));
        assertEquals("Archive", now.field(p, "Mail folder").getStringValue());
        assertEquals(server.validity("Archive"), now.field(p, "Folder validity").getLong().getValue());
        assertEquals(movedUid, now.field(p, "Message number in folder").getLong().getValue());
        assertEquals(versions.getFirst().referencedComponent(), now.referencedComponent());
        assertEquals(1, KourierView.of(commits).latest(KourierPattern.MAIL_MESSAGE).size());
        assertArrayEquals(raw, MailKourier.messageContent(commits, GoldenKouriers.key("Golden language service")));
    }

    @Test
    void twoCopiesOfOneMessageLaunchOneKourierAndDoNotMoveItBackAndForth() throws Exception {
        server.createFolder("Archive");
        server.deliver("INBOX", figures(), RECEIVED, new Flags());
        server.deliver("Archive", figures(), RECEIVED.plusSeconds(30), new Flags());
        MailLaunchService service = service(List.of("INBOX", "Archive"));

        MailLaunchService.ScanOutcome first = service.scan(Instant.EPOCH);
        MailLaunchService.ScanOutcome second = service.scan(Instant.EPOCH);

        UUID kourier = MailKourier.kourierId("figures-1@mail.example.org");
        assertEquals(List.of(kourier), first.launched());
        assertEquals(List.of(), first.relocated());
        assertEquals(List.of(), second.relocated());
        assertEquals(List.of(kourier), station.kouriers());
        assertEquals(1, station.commits(kourier).orElseThrow().size());
    }

    @Test
    void theServiceIsTheMailAdapterServiceAndAddsNothingToAKourierItHasNotScanned() {
        MailLaunchService service = service(List.of("INBOX"));

        assertEquals(GoldenKouriers.service("Golden mail adapter"), service.service());
        assertEquals(java.util.Optional.empty(), service.contribute(List.of()));
        assertEquals(java.util.Optional.empty(), service.contribute(GoldenKouriers.fresh()));
    }

    private MailLaunchService service(List<String> folders) {
        return new MailLaunchService(server.adapter(folders, ""), registry,
                GoldenKouriers.key("Golden mail adapter"), POLICY, 16L, station);
    }

    private static byte[] figures() {
        return ImapTestServer.message(
                "Message-ID: <figures-1@mail.example.org>",
                "Date: Mon, 07 Dec 2026 15:32:10 +0000",
                "From: Dana Example <dana@example.org>",
                "To: Owner Example <owner@example.net>",
                "Subject: " + SUBJECT,
                UNLISTED_HEADER,
                "MIME-Version: 1.0",
                "Content-Type: text/plain; charset=utf-8",
                "",
                BODY_ONE,
                BODY_TWO);
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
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
}
