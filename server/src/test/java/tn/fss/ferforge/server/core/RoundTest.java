package tn.fss.ferforge.server.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** F1 and ADR 0006: only elapsed monotonic time decides whether a round is open (T7, T8). */
class RoundTest {

    private final FakeClock clock = new FakeClock();
    private final Round round = Round.open("R1", List.of("team-A", "team-B"), 600, clock);

    @Test
    void openUntilItsDurationHasElapsed() {
        assertTrue(round.isOpen(clock));
        clock.advanceSeconds(599);
        assertTrue(round.isOpen(clock));
        clock.advanceSeconds(1);
        assertFalse(round.isOpen(clock));
    }

    @Test
    void settingTheSystemDateBackDoesNotReopenARound() {
        clock.advanceSeconds(601);
        clock.changeSystemDateByHours(-24);
        assertFalse(round.isOpen(clock));
    }

    @Test
    void settingTheSystemDateForwardDoesNotCloseARound() {
        clock.changeSystemDateByHours(+24);
        assertTrue(round.isOpen(clock));
        assertEquals(600_000, round.remainingMillis(clock));
    }

    @Test
    void remainingTimeNeverGoesBelowZero() {
        clock.advanceSeconds(900);
        assertEquals(0, round.remainingMillis(clock));
    }

    @Test
    void anExtensionAddsTimeAndACloseEndsTheRoundAtOnce() {
        round.extend(60);
        assertEquals(660_000, round.remainingMillis(clock));
        round.close();
        assertFalse(round.isOpen(clock));
        assertEquals(0, round.remainingMillis(clock));
    }

    @Test
    void aResumedRoundRunsForWhatWasLeftWithTheSameNonce() {
        Round resumed = Round.resume("R1", List.of("team-A"), 30_000, round.nonce(), clock);
        assertTrue(resumed.isOpen(clock));
        assertEquals(round.nonce(), resumed.nonce());
        clock.advanceSeconds(30);
        assertFalse(resumed.isOpen(clock));
        assertFalse(Round.resume("R1", List.of("team-A"), -5, "n", clock).isOpen(clock));
    }

    @Test
    void eachRoundHasItsOwnNonce() {
        Round other = Round.open("R1", List.of("team-A"), 600, clock);
        assertFalse(round.nonce().equals(other.nonce()));
        assertEquals(32, round.nonce().length());
    }
}
