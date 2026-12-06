package tn.fss.ferforge.projector;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    @Test
    void theRowsShrinkAboveTenTeams() {
        assertFalse(ProjectorApp.isDense(10));
        assertTrue(ProjectorApp.isDense(11));
    }

    @Test
    void aLineHoldsOnlyWhatTheRoomMaySee() {
        // no team id, no judge, no per-judge mark: a new field here must be a deliberate, reviewed choice
        assertEquals(List.of("rank", "team", "average", "evaluations"),
                java.util.Arrays.stream(ProjectorApp.Line.class.getRecordComponents()).map(c -> c.getName()).toList());
    }
}
