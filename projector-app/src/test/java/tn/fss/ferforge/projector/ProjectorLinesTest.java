package tn.fss.ferforge.projector;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.messaging.RankingEvent;

/** F19: what each line of the projector says. */
class ProjectorLinesTest {

    @Test
    void eachLineShowsRankNameAverageOutOfTheMaximumAndEvaluations() {
        var rows = List.of(new RankingEvent.Row("team-b", "Équipe B", 185, 2), new RankingEvent.Row("team-a", "Team A", 70, 1));
        assertEquals(List.of(new ProjectorApp.Line("1", "Équipe B", "18.5 / 30.0", "2"),
                new ProjectorApp.Line("2", "Team A", "7.0 / 30.0", "1")), ProjectorApp.lines(rows, 300));
    }
}
