package tn.fss.ferforge.messaging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import org.junit.jupiter.api.Test;

/** F6: the ranking event's JSON shape, which every screen reads. */
class RankingEventTest {

    @Test
    void anEventSurvivesItsJsonForm() {
        var event = new RankingEvent(7, "R1", List.of(new RankingEvent.Row("team-A", 160, 2), new RankingEvent.Row("team-B", 70, 1)));
        var back = RankingEvent.fromJson(event.toJson());
        assertEquals(event, back);
    }

    @Test
    void averagesAreComputedFromTotalAndCount() {
        var row = new RankingEvent.Row("team-A", 160, 2);
        assertEquals(80, row.averageTenths());
        assertEquals(0, new RankingEvent.Row("team-C", 0, 0).averageTenths());
    }

    @Test
    void anotherEventTypeIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> RankingEvent.fromJson("{\"type\":\"presence\",\"seq\":1}"));
    }
}
