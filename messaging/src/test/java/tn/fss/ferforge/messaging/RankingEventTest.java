package tn.fss.ferforge.messaging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import org.junit.jupiter.api.Test;

/** F6: the ranking event's JSON shape, which every screen reads. */
class RankingEventTest {

    @Test
    void anEventSurvivesItsJsonForm() {
        var event = new RankingEvent(7, "R1", 300, List.of(new RankingEvent.Row("team-a", "Team A", 185, 2),
                new RankingEvent.Row("team-b", "Équipe B", 70, 1)));
        assertEquals(event, RankingEvent.fromJson(event.toJson()));
    }

    @Test
    void theJsonNamesEveryField() {
        var event = new RankingEvent(3, "R1", 300, List.of(new RankingEvent.Row("team-a", "Team A", 185, 2)));
        assertEquals("{\"maxTenths\":300,\"roundId\":\"R1\",\"rows\":[{\"averageTenths\":185,\"count\":2,\"name\":\"Team A\","
                + "\"teamId\":\"team-a\"}],\"seq\":3,\"type\":\"ranking\"}", event.toJson());
    }

    @Test
    void anotherEventTypeIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> RankingEvent.fromJson("{\"type\":\"presence\",\"seq\":1}"));
    }
}
