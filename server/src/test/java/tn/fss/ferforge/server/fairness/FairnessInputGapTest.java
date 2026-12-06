package tn.fss.ferforge.server.fairness;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.server.core.Journal;

/** Design F13: the time between one judge's evaluations, at its limits, on records written by hand. */
class FairnessInputGapTest {

    private static final long WEEK = 604_800_000L;

    @SuppressWarnings("unchecked")
    private static List<Object> gaps(long... sentAt) {
        Map<String, Object> grid = Map.of("id", "g", "title", "Grid", "mode", "jury",
                "criteria", List.of(Map.of("id", "overall", "label", "Overall", "labelFr", "Global", "maxTenths", 100, "stepTenths", 5)));
        List<Journal.Entry> entries = new ArrayList<>();
        entries.add(new Journal.Entry(0, "event-created", Map.of("teams", List.of(Map.of("id", "t1", "name", "T1", "onTime", true)),
                "grid", grid), 0, "", "ab".repeat(32)));
        entries.add(new Journal.Entry(1, "round-opened", Map.of("roundId", "R1", "teams", List.of("t1")), 0, "", "ab".repeat(32)));
        for (long at : sentAt) {
            entries.add(new Journal.Entry(entries.size(), "score", Map.of("roundId", "R1", "teamId", "t1", "judgeId", "j1",
                    "marks", Map.of("overall", 50), "bonus", List.of()), at, "", "cd".repeat(32)));
        }
        return ((List<Map<String, Object>>) FairnessInput.of(entries, "R1", 0).get("evaluations")).stream().map(e -> e.get("gapMillis")).toList();
    }

    @Test
    void gapsOfZeroAndOfExactlyAWeekAreKeptLongerOrNegativeOnesAreNot() {
        assertEquals(List.of(-1L, 0L), gaps(1_000, 1_000));
        assertEquals(List.of(-1L, WEEK), gaps(1_000, 1_000 + WEEK));
        assertEquals(List.of(-1L, -1L), gaps(1_000, 1_001 + WEEK));
        assertEquals(List.of(-1L, -1L), gaps(1_000, 999));
    }
}
