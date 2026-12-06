package tn.fss.ferforge.load;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** N1: delays summarised by the nearest-rank percentile, as in the judge bot. */
class StatsTest {

    @Test
    void nearestRankPercentiles() {
        List<Double> values = new ArrayList<>();
        for (int i = 1; i <= 100; i++) {
            values.add((double) (101 - i)); // out of order on purpose
        }
        Stats stats = Stats.of(values);
        assertEquals(50.0, stats.percentile(50));
        assertEquals(95.0, stats.percentile(95));
        assertEquals(100.0, stats.percentile(100));
        assertEquals(1.0, stats.percentile(0.5));
        assertEquals(100, stats.count());
    }

    @Test
    void summaryNamesMedianP95MaxAndCount() {
        assertEquals("median 2.0, p95 3.0, max 3.0 (n=3)", Stats.of(List.of(3.0, 1.0, 2.0)).summary());
        assertEquals("no values", Stats.of(List.of()).summary());
        assertTrue(Double.isNaN(Stats.of(List.of()).percentile(50)));
    }
}
