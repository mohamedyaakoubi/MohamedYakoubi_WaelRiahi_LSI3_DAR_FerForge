package tn.fss.ferforge.gateway;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Wrong codes through the gateway (threat model T69): always below the server's 10 failures a minute. */
class EnrollGuardTest {

    private static final long MINUTE = 60_000_000_000L;
    private long now = 7 * MINUTE;
    private final EnrollGuard guard = new EnrollGuard(() -> now);

    private void fail(String address) {
        assertTrue(guard.start(address));
        guard.finish(address, true);
    }

    @Test
    void oneAddressStopsAtFiveAndOthersGoOn() {
        for (int i = 0; i < 5; i++) {
            fail("a");
        }
        assertFalse(guard.start("a"));
        assertTrue(guard.start("b"));
        guard.finish("b", false);
        now += MINUTE;
        assertTrue(guard.start("a"));
    }

    @Test
    void allAddressesTogetherStopAtEight() {
        for (int i = 0; i < 8; i++) {
            fail("a" + i);
        }
        assertFalse(guard.start("fresh"));
        now += MINUTE;
        assertTrue(guard.start("fresh"));
    }

    @Test
    void waitingAttemptsCountAsIfTheyWouldFail() {
        for (int i = 0; i < 8; i++) {
            assertTrue(guard.start("a" + i));
        }
        assertFalse(guard.start("ninth"));
        guard.finish("a0", false);
        assertTrue(guard.start("ninth"), "a good code gives its place back");
    }

    @Test
    void goodCodesNeverCount() {
        for (int i = 0; i < 30; i++) {
            assertTrue(guard.start("class"));
            guard.finish("class", false);
        }
    }
}
