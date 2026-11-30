package tn.fss.ferforge.server.presence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** F7, threat model T39 and the S4 failure rows: who is here, by the server's own clock. */
class PresenceTest {

    private static final long SECOND = 1_000_000_000L;
    private final Presence presence = new Presence();

    @Test
    void aJudgeIsOnlineForSixSecondsAfterItsLastHeartbeat() {
        presence.accept("rev-1", 1, 100 * SECOND);
        assertEquals(List.of(new Presence.Row("rev-1", true, 0)), presence.snapshot(List.of("rev-1"), 100 * SECOND));
        assertEquals(List.of(new Presence.Row("rev-1", true, 6)), presence.snapshot(List.of("rev-1"), 106 * SECOND),
                "two lost heartbeats change nothing");
        assertEquals(List.of(new Presence.Row("rev-1", false, 6)), presence.snapshot(List.of("rev-1"), 106 * SECOND + 1));
    }

    @Test
    void aJudgeNeverSeenIsOfflineWithNoTime() {
        assertEquals(List.of(new Presence.Row("judge-1", false, -1)), presence.snapshot(List.of("judge-1"), 5 * SECOND));
    }

    @Test
    void anOldOrRepeatedNumberIsDroppedAndCounted() {
        assertTrue(presence.accept("rev-1", 10, SECOND));
        assertFalse(presence.accept("rev-1", 10, 2 * SECOND));
        assertFalse(presence.accept("rev-1", 9, 3 * SECOND));
        assertTrue(presence.isNew("rev-1", 11));
        assertFalse(presence.isNew("rev-1", 10));
        assertTrue(presence.isNew("rev-2", 1), "each judge has its own numbers");
        assertEquals(Map.of("old or repeated sequence number", 2L), presence.dropped());
        assertEquals(2, presence.snapshot(List.of("rev-1"), 3 * SECOND).get(0).secondsSinceLastSeen(),
                "seen last at 1 s: the dropped heartbeats at 2 s and 3 s do not count as seen");
    }

    @Test
    void judgesOnlineComeFirstThenByName() {
        presence.accept("rev-2", 1, 100 * SECOND);
        presence.accept("judge-9", 1, 90 * SECOND);
        List<Presence.Row> rows = presence.snapshot(List.of("rev-1", "judge-9", "rev-2", "rev-0"), 100 * SECOND);
        assertEquals(List.of("rev-2", "judge-9", "rev-0", "rev-1"), rows.stream().map(Presence.Row::judgeId).toList());
    }

    @Test
    void droppedHeartbeatsAreCountedByReason() {
        presence.drop("bad signature");
        presence.drop("bad signature");
        presence.drop("unknown judge");
        assertEquals(Map.of("bad signature", 2L, "unknown judge", 1L), presence.dropped());
    }
}
