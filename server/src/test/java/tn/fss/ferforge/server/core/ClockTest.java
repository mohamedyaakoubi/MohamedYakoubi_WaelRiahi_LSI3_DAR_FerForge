package tn.fss.ferforge.server.core;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** ADR 0006: the real clock the server runs on. */
class ClockTest {

    @Test
    void theMonotonicClockMovesForwardWithTime() throws Exception {
        long before = Clock.SYSTEM.monotonicNanos();
        Thread.sleep(30);
        long after = Clock.SYSTEM.monotonicNanos();
        assertTrue(after - before >= 20_000_000L, "at least 20 ms should have passed");
    }

    @Test
    void theWallClockIsTheSystemDate() {
        long now = System.currentTimeMillis();
        assertTrue(Math.abs(Clock.SYSTEM.wallMillis() - now) < 5_000);
    }
}
