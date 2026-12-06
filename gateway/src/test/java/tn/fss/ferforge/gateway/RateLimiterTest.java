package tn.fss.ferforge.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Sliding-window limits (threat model T64, T65). The clock starts away from 0, so a sign error shows. */
class RateLimiterTest {

    private long now = 5_000;
    private final RateLimiter limiter = new RateLimiter(2, 100, 3, () -> now);

    @Test
    void theLimitHoldsAndTheWindowSlides() {
        assertTrue(limiter.tryAcquire("a"));
        now += 40;
        assertTrue(limiter.tryAcquire("a"));
        assertFalse(limiter.tryAcquire("a"));
        assertEquals(2, limiter.count("a"));
        assertTrue(limiter.tryAcquire("b"), "another key has its own limit");
        now += 59;
        assertFalse(limiter.tryAcquire("a"), "the first event is 99 old");
        now += 1;
        assertTrue(limiter.tryAcquire("a"), "the first event left the window at 100");
        assertFalse(limiter.tryAcquire("a"), "the second is still in it");
    }

    @Test
    void aFullTableKeepsLiveLimitsAndRefusesNewKeys() {
        limiter.add("old");
        now += 100;
        limiter.tryAcquire("live");
        limiter.tryAcquire("live");
        limiter.tryAcquire("other");
        assertEquals(3, limiter.keys());
        assertTrue(limiter.tryAcquire("new"), "the old key made room");
        assertEquals(3, limiter.keys());
        assertFalse(limiter.tryAcquire("live"), "the live limit survived the clean-up");
        assertFalse(limiter.tryAcquire("newer"), "every key is live");
        assertTrue(limiter.tryAcquire("other"), "a tracked key still counts");
        assertEquals(3, limiter.keys());
    }

    @Test
    void limitsMustBePositive() {
        assertThrows(IllegalArgumentException.class, () -> new RateLimiter(0, 1, 1, () -> 0));
        assertThrows(IllegalArgumentException.class, () -> new RateLimiter(1, 0, 1, () -> 0));
        assertThrows(IllegalArgumentException.class, () -> new RateLimiter(1, 1, 0, () -> 0));
        new RateLimiter(1, 1, 1, () -> 0);
    }
}
