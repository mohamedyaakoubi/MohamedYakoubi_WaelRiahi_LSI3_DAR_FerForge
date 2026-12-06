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
    void equalAveragesShareARankAndTeamsWithNoEvaluationComeLastWithoutOne() {
        var first = new RankingEvent.Row("a", "A", 190, 3);
        var tied1 = new RankingEvent.Row("b", "B", 180, 4);
        var tied2 = new RankingEvent.Row("c", "C", 180, 4);
        var none = new RankingEvent.Row("d", "D", 10, 0); // only the points the system fills in
        var last = new RankingEvent.Row("e", "E", 0, 1);
        assertEquals(List.of(new RankingEvent.Ranked(1, first), new RankingEvent.Ranked(2, tied1), new RankingEvent.Ranked(2, tied2),
                new RankingEvent.Ranked(4, last), new RankingEvent.Ranked(0, none)),
                RankingEvent.ranked(List.of(first, tied1, tied2, none, last)));
        assertEquals(List.of(), RankingEvent.ranked(List.of()));
    }

    @Test
    void anotherEventTypeIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> RankingEvent.fromJson("{\"type\":\"presence\",\"seq\":1}"));
    }
}
