package tn.fss.ferforge.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** N1: the delay summary uses the nearest-rank percentile. */
class DelaysTest {

    @Test
    void percentilesOfOneToTwenty() {
        Delays delays = new Delays();
        for (int i = 20; i >= 1; i--) {
            delays.add(i);
        }
        assertEquals(10, delays.percentile(50));
        assertEquals(19, delays.percentile(95));
        assertEquals(20, delays.percentile(100));
        assertEquals(1, delays.percentile(1));
        assertEquals("median 10.0, p95 19.0, max 20.0 (n=20)", delays.summary());
    }

    @Test
    void oneValueIsEveryPercentileAndNoValueIsSaidPlainly() {
        Delays one = new Delays();
        one.add(42.5);
        assertEquals(42.5, one.percentile(50));
        assertEquals(42.5, one.percentile(95));
        Delays none = new Delays();
        assertTrue(Double.isNaN(none.percentile(50)));
        assertEquals("no values", none.summary());
    }
}
