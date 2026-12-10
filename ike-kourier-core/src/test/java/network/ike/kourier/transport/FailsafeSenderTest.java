package network.ike.kourier.transport;

import network.ike.kourier.Commit;
import network.ike.kourier.KourierFile;
import network.ike.kourier.api.Failsafe;
import network.ike.kourier.api.KourierTransport;
import network.ike.kourier.golden.GoldenKouriers;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The sender with the failsafe and the file transport together, on a stepped clock: what is
 * sent again is the file first sent, on the 5, 10, 20, 40, 60, 60 minute schedule, until an
 * answer is observed.
 */
class FailsafeSenderTest {

    private final SteppedClock clock = new SteppedClock(Instant.parse("2026-12-07T15:40:00Z"));
    private final ResendFailsafe failsafe = new ResendFailsafe();
    private final FileKourierTransport transport = new FileKourierTransport();
    private final List<Commit> fresh = GoldenKouriers.fresh();
    private final UUID kourier = fresh.getFirst().kourier();
    private final String freshName = KourierTransport.fileName(kourier, Golden.headHash(fresh));

    @Test
    void theSameBytesAreSentAgainOnTheScheduleUntilAnAnswerIsObserved(@TempDir Path folder) throws IOException {
        FailsafeSender sender = new FailsafeSender(GoldenKouriers.service("Golden mail adapter"), transport,
                failsafe, clock);
        Path delivered = folder.resolve(freshName);

        byte[] first = sender.send(folder.toString(), fresh);

        assertArrayEquals(Files.readAllBytes(Path.of("golden", "mail-fresh.kourier.pb")), first);
        assertArrayEquals(first, Files.readAllBytes(delivered));

        int attempt = 1;
        for (int minutes : new int[] {5, 10, 20, 40, 60, 60}) {
            Files.delete(delivered);
            clock.step(Duration.ofMinutes(minutes).minusSeconds(1));
            assertEquals(List.of(), sender.resendDue(), "nothing is sent before " + minutes + " minutes");
            assertFalse(Files.exists(delivered));

            clock.step(Duration.ofSeconds(1));
            attempt++;
            assertEquals(List.of(new Failsafe.Resend(kourier, fresh.getFirst().id(), folder.toString(), attempt)),
                    sender.resendDue());
            assertArrayEquals(first, Files.readAllBytes(delivered), "a resend is the file first sent");
            assertEquals(List.of(freshName), Golden.names(folder));
        }

        sender.observed(GoldenKouriers.midRound());
        Files.delete(delivered);
        clock.step(Duration.ofDays(1));

        assertEquals(List.of(), sender.resendDue());
        assertFalse(Files.exists(delivered), "nothing is sent after an answer");
    }

    @Test
    void aKourierWhoseHeadIsAnotherServicesIsNotWatched(@TempDir Path folder) throws IOException {
        FailsafeSender sender = new FailsafeSender(GoldenKouriers.service("Golden curator"), transport,
                failsafe, clock);

        sender.send(folder.toString(), fresh);
        clock.step(Duration.ofHours(3));

        assertEquals(List.of(), sender.resendDue());
    }

    @Test
    void aSettledKourierIsDeliveredAndNotSentAgainOnceObservedAtRest(@TempDir Path folder) throws IOException {
        List<Commit> settled = GoldenKouriers.settled();
        FailsafeSender sender = new FailsafeSender(GoldenKouriers.service("Golden kernel"), transport,
                failsafe, clock);

        byte[] sent = sender.send(folder.toString(), settled);

        assertArrayEquals(Golden.settledBytes(), sent);
        assertTrue(failsafe.waiting(kourier, settled.getLast().id(), folder.toString()));

        sender.observed(settled);
        clock.step(Duration.ofHours(3));

        assertEquals(List.of(), sender.resendDue());
    }

    @Test
    void aFailedFirstDeliveryIsSentAgainOnTheSchedule(@TempDir Path parent) throws IOException {
        FailsafeSender sender = new FailsafeSender(GoldenKouriers.service("Golden mail adapter"), transport,
                failsafe, clock);
        Path absent = parent.resolve("absent");

        assertThrows(IOException.class, () -> sender.send(absent.toString(), fresh));
        assertTrue(failsafe.waiting(kourier, fresh.getFirst().id(), absent.toString()));

        Files.createDirectory(absent);
        clock.step(Duration.ofMinutes(5).minusSeconds(1));
        assertEquals(List.of(), sender.resendDue());
        clock.step(Duration.ofSeconds(1));
        assertEquals(1, sender.resendDue().size());
        try (java.util.stream.Stream<Path> delivered = Files.list(absent)) {
            List<Path> files = delivered.toList();
            assertEquals(1, files.size());
            assertArrayEquals(KourierFile.bytes(fresh), Files.readAllBytes(files.getFirst()));
        }
    }

    @Test
    void aHeadThatIsNotTheServicesOwnIsNotRecordedWhenItsDeliveryFails(@TempDir Path parent) {
        FailsafeSender sender = new FailsafeSender(GoldenKouriers.service("Golden kernel"), transport,
                failsafe, clock);
        String absent = parent.resolve("absent").toString();

        assertThrows(IOException.class, () -> sender.send(absent, fresh));

        assertFalse(failsafe.waiting(kourier, fresh.getFirst().id(), absent));
    }

    @Test
    void aFailedResendIsTriedAgainAtTheNextWait(@TempDir Path parent) throws IOException {
        FailsafeSender sender = new FailsafeSender(GoldenKouriers.service("Golden mail adapter"), transport,
                failsafe, clock);
        Path folder = Files.createDirectory(parent.resolve("in"));
        Path delivered = folder.resolve(freshName);
        byte[] first = sender.send(folder.toString(), fresh);
        Files.delete(delivered);
        Files.delete(folder);

        clock.step(Duration.ofMinutes(5));
        assertThrows(IOException.class, sender::resendDue);

        Files.createDirectory(folder);
        clock.step(Duration.ofMinutes(10));
        assertEquals(List.of(new Failsafe.Resend(kourier, fresh.getFirst().id(), folder.toString(), 3)),
                sender.resendDue());
        assertArrayEquals(first, Files.readAllBytes(delivered));
    }
}
