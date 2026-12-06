package tn.fss.ferforge.server.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Threat model T76, ASVS v5.0.0-2.4.1 and 15.2.2: each judge's allowance of remote calls. */
class CallLimitTest {

    private static final long SECOND = 1_000_000_000L;
    private final FakeClock clock = new FakeClock();

    private static int allowed(CallLimit limit, String key, int tries) {
        int n = 0;
        for (int i = 0; i < tries; i++) {
            if (limit.tryCall(key)) {
                n++;
            }
        }
        return n;
    }

    @Test
    void aJudgeMayMakeTheBurstAtOnceAndNotOneMore() {
        CallLimit limit = new CallLimit(30, 2 * SECOND, clock);
        assertEquals(30, allowed(limit, "rev-1", 31));
        assertFalse(limit.tryCall("rev-1"));
    }

    @Test
    void oneCallComesBackAfterEachRefillPeriodAndNotBefore() {
        CallLimit limit = new CallLimit(3, 2 * SECOND, clock);
        assertEquals(3, allowed(limit, "rev-1", 3));
        clock.advanceNanos(2 * SECOND - 1);
        assertFalse(limit.tryCall("rev-1"), "one nanosecond too early");
        clock.advanceNanos(1);
        assertTrue(limit.tryCall("rev-1"));
        assertFalse(limit.tryCall("rev-1"));
        clock.advanceNanos(5 * SECOND); // two and a half periods: two calls, the half is kept
        assertEquals(2, allowed(limit, "rev-1", 3));
        clock.advanceNanos(SECOND);
        assertTrue(limit.tryCall("rev-1"), "the half period kept from before completes one call");
    }

    @Test
    void aLongPauseNeverGivesMoreThanTheBurst() {
        CallLimit limit = new CallLimit(3, 2 * SECOND, clock);
        allowed(limit, "rev-1", 3);
        clock.advanceNanos(3600 * SECOND);
        assertEquals(3, allowed(limit, "rev-1", 10));
    }

    @Test
    void eachJudgeHasAnAllowanceOfTheirOwn() {
        CallLimit limit = new CallLimit(2, 2 * SECOND, clock);
        assertEquals(2, allowed(limit, "rev-1", 5));
        assertEquals(2, allowed(limit, "rev-2", 5), "rev-1's calls never use rev-2's allowance");
    }

    @Test
    void anHonestJudgeIsNeverRefused() {
        // the judge app asks for the round every 30 s and sends a handful of evaluations a minute;
        // while an AI check runs it asks once a second, for at most 130 s
        CallLimit scores = CallLimit.forScores(clock);
        CallLimit checks = CallLimit.forChecks(clock);
        for (int second = 0; second < 600; second++) {
            if (second % 10 == 0) {
                assertTrue(scores.tryCall("rev-1"), "evaluation at second " + second);
            }
            if (second < 130) {
                assertTrue(checks.tryCall("rev-1"), "check at second " + second);
            }
            clock.advanceNanos(SECOND);
        }
    }

    @Test
    void aRunawayAppIsHeldToTheRefillRate() {
        CallLimit scores = CallLimit.forScores(clock);
        int inAMinute = 0;
        for (int tenth = 0; tenth < 600; tenth++) {
            inAMinute += allowed(scores, "rev-1", 10); // 100 calls a second
            clock.advanceNanos(SECOND / 10);
        }
        assertEquals(30 + 29, inAMinute, "the burst, then one at each 2 s mark from 2 s to 58 s");
    }

    @Test
    void aZeroOrNegativeSettingIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new CallLimit(0, SECOND, clock));
        assertThrows(IllegalArgumentException.class, () -> new CallLimit(1, 0, clock));
    }
}
