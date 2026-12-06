package tn.fss.ferforge.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** One-time challenges (threat model T63). */
class ChallengesTest {

    private long now = 9 * Challenges.VALID_NANOS;
    private final Challenges challenges = new Challenges(() -> now);

    @Test
    void aChallengeWorksOnce() {
        String a = challenges.issue().orElseThrow();
        String b = challenges.issue().orElseThrow();
        assertNotEquals(a, b);
        assertEquals(43, a.length(), "32 random bytes");
        assertTrue(challenges.use(a));
        assertFalse(challenges.use(a));
        assertTrue(challenges.use(b));
        assertFalse(challenges.use("never given"));
    }

    @Test
    void aChallengeLastsSixtySeconds() {
        String a = challenges.issue().orElseThrow();
        String b = challenges.issue().orElseThrow();
        now += Challenges.VALID_NANOS - 1;
        assertTrue(challenges.use(a));
        now += 1;
        assertFalse(challenges.use(b));
    }

    @Test
    void theTableIsBoundedAndExpiredOnesMakeRoom() {
        challenges.issue();
        now += Challenges.VALID_NANOS / 2;
        String live = null;
        for (int i = 1; i < Challenges.MAX_LIVE; i++) {
            live = challenges.issue().orElseThrow();
        }
        assertTrue(challenges.issue().isEmpty());
        now += Challenges.VALID_NANOS / 2;
        assertTrue(challenges.issue().isPresent());
        assertEquals(Challenges.MAX_LIVE, challenges.kept());
        assertTrue(challenges.use(live), "a live one survived the clean-up");
    }
}
