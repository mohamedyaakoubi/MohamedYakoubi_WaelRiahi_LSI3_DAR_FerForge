package tn.fss.ferforge.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** A countdown stays short for a round of minutes and readable for a round of days. */
class DurationsTest {

    @Test
    void minutesThenHoursThenDays() {
        assertEquals("0:00", Durations.left(-5));
        assertEquals("0:59", Durations.left(59));
        assertEquals("59:59", Durations.left(3_599));
        assertEquals("1:00:00", Durations.left(3_600));
        assertEquals("23:59:59", Durations.left(86_399));
        assertEquals("1 d 00:00", Durations.left(86_400));
        assertEquals("6 d 23:59", Durations.left(7 * 86_400 - 1));
    }
}
