package network.ike.kourier.transport;

import network.ike.kourier.Commit;
import network.ike.kourier.CommitBuilder;
import network.ike.kourier.KourierTerm;
import network.ike.kourier.api.Failsafe;
import network.ike.kourier.golden.GoldenKouriers;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The failsafe against rules D2 and D7. Time is stepped by passing later instants.
 */
class ResendFailsafeTest {

    private static final String LOCATOR = "stand-in.invalid:/srv/kouriers";
    private static final Instant START = Instant.parse("2026-12-07T15:40:00Z");

    private final List<Commit> settled = GoldenKouriers.settled();
    private final UUID kourier = settled.getFirst().kourier();
    private final Commit launch = settled.get(0);
    private final Commit roundOne = settled.get(3);

    @Test
    void anUnansweredHeadIsDueAfterFiveTenTwentyFortySixtyAndSixtyMinutes() {
        ResendFailsafe failsafe = new ResendFailsafe();
        failsafe.sent(kourier, launch.id(), LOCATOR, START);

        Instant now = START;
        int attempt = 1;
        for (int minutes : new int[] {5, 10, 20, 40, 60, 60, 60}) {
            assertEquals(List.of(), failsafe.due(now.plus(Duration.ofMinutes(minutes)).minusMillis(1)),
                    "nothing is due before " + minutes + " minutes have passed");
            now = now.plus(Duration.ofMinutes(minutes));
            attempt++;
            assertEquals(List.of(new Failsafe.Resend(kourier, launch.id(), LOCATOR, attempt)), failsafe.due(now));
            assertEquals(List.of(), failsafe.due(now), "a delivery is due once for each wait");
        }
    }

    @Test
    void theScheduleStopsWhenAnotherServiceAnswersTheHead() {
        ResendFailsafe failsafe = new ResendFailsafe();
        failsafe.sent(kourier, launch.id(), LOCATOR, START);
        assertEquals(1, failsafe.due(START.plus(Duration.ofMinutes(5))).size());
        assertEquals(1, failsafe.due(START.plus(Duration.ofMinutes(15))).size());

        failsafe.observed(GoldenKouriers.fresh());
        assertTrue(failsafe.waiting(kourier, launch.id(), LOCATOR), "the head alone is no answer");

        failsafe.observed(GoldenKouriers.midRound());

        assertFalse(failsafe.waiting(kourier, launch.id(), LOCATOR));
        assertEquals(List.of(), failsafe.due(START.plus(Duration.ofDays(2))));
    }

    @Test
    void anAnswerThatReachesTheHeadThroughOtherCommitsCounts() {
        ResendFailsafe failsafe = new ResendFailsafe();
        Commit scored = settled.get(1);
        failsafe.sent(kourier, scored.id(), LOCATOR, START);

        failsafe.observed(settled.subList(0, 3));
        assertTrue(failsafe.waiting(kourier, scored.id(), LOCATOR), "a commit beside the head is no answer");

        failsafe.observed(settled.subList(0, 4));
        assertFalse(failsafe.waiting(kourier, scored.id(), LOCATOR));
    }

    @Test
    void aLaterCommitByTheSameServiceIsNoAnswer() {
        UUID kernel = GoldenKouriers.service("Golden kernel");
        Commit again = new CommitBuilder(kourier, kernel, KourierTerm.KOURIER_MODULE.id(), roundOne.time() + 1,
                List.of(roundOne)).seal(GoldenKouriers.key("Golden kernel"));
        List<Commit> commits = new ArrayList<>(settled.subList(0, 4));
        commits.add(again);
        ResendFailsafe failsafe = new ResendFailsafe();
        failsafe.sent(kourier, roundOne.id(), LOCATOR, START);

        failsafe.observed(commits);

        assertTrue(failsafe.waiting(kourier, roundOne.id(), LOCATOR));
        assertEquals(1, failsafe.due(START.plus(Duration.ofMinutes(5))).size());

        commits.add(settled.get(4));
        failsafe.observed(commits);

        assertFalse(failsafe.waiting(kourier, roundOne.id(), LOCATOR), "the curator's commit answers the head");
    }

    @Test
    void aKourierAtRestIsNotSentAgain() {
        ResendFailsafe failsafe = new ResendFailsafe();
        Commit roundTwo = settled.get(5);
        failsafe.sent(kourier, roundTwo.id(), LOCATOR, START);
        assertTrue(failsafe.waiting(kourier, roundTwo.id(), LOCATOR));

        failsafe.observed(settled);

        assertFalse(failsafe.waiting(kourier, roundTwo.id(), LOCATOR));
        assertEquals(List.of(), failsafe.due(START.plus(Duration.ofDays(2))));
    }

    @Test
    void aNewHeadReplacesTheOldOneAndStartsFromFiveMinutes() {
        ResendFailsafe failsafe = new ResendFailsafe();
        failsafe.sent(kourier, launch.id(), LOCATOR, START);
        assertEquals(1, failsafe.due(START.plus(Duration.ofMinutes(5))).size());

        Instant later = START.plus(Duration.ofMinutes(7));
        failsafe.sent(kourier, roundOne.id(), LOCATOR, later);

        assertFalse(failsafe.waiting(kourier, launch.id(), LOCATOR));
        assertEquals(List.of(), failsafe.due(later.plus(Duration.ofMinutes(4))));
        assertEquals(List.of(new Failsafe.Resend(kourier, roundOne.id(), LOCATOR, 2)),
                failsafe.due(later.plus(Duration.ofMinutes(5))));
    }

    @Test
    void recordingTheSameHeadAgainDoesNotResetItsSchedule() {
        ResendFailsafe failsafe = new ResendFailsafe();
        failsafe.sent(kourier, launch.id(), LOCATOR, START);
        Instant first = START.plus(Duration.ofMinutes(5));
        assertEquals(1, failsafe.due(first).size());

        failsafe.sent(kourier, launch.id(), LOCATOR, first);

        assertEquals(List.of(), failsafe.due(first.plus(Duration.ofMinutes(9))));
        assertEquals(List.of(new Failsafe.Resend(kourier, launch.id(), LOCATOR, 3)),
                failsafe.due(first.plus(Duration.ofMinutes(10))));
    }

    @Test
    void eachLocatorHasItsOwnSchedule() {
        ResendFailsafe failsafe = new ResendFailsafe();
        String other = "stand-in.invalid:/srv/elsewhere";
        failsafe.sent(kourier, launch.id(), LOCATOR, START);
        failsafe.sent(kourier, launch.id(), other, START.plus(Duration.ofMinutes(2)));

        assertEquals(List.of(new Failsafe.Resend(kourier, launch.id(), LOCATOR, 2)),
                failsafe.due(START.plus(Duration.ofMinutes(5))));
        assertEquals(List.of(new Failsafe.Resend(kourier, launch.id(), other, 2)),
                failsafe.due(START.plus(Duration.ofMinutes(7))));
    }

    @Test
    void theWaitDoublesFromFiveMinutesToOneHour() {
        ResendFailsafe failsafe = new ResendFailsafe();
        List<Long> minutes = new ArrayList<>();
        for (int attempts = 1; attempts <= 8; attempts++) {
            minutes.add(failsafe.waitAfter(attempts).toMinutes());
        }
        assertEquals(List.of(5L, 10L, 20L, 40L, 60L, 60L, 60L, 60L), minutes);
    }
}
