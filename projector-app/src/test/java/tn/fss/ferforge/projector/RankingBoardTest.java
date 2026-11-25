package tn.fss.ferforge.projector;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.messaging.RankingEvent;

/** F6 and F19: the board shows the newest ranking, ignores late events and notices missed ones. */
class RankingBoardTest {

    private static RankingEvent event(long seq, long teamATotal) {
        return new RankingEvent(seq, "R1", List.of(new RankingEvent.Row("team-A", teamATotal, 1)));
    }

    @Test
    void theNewestEventIsShown() {
        RankingBoard board = new RankingBoard();
        assertTrue(board.apply(event(1, 70)));
        assertTrue(board.apply(event(2, 80)));
        assertEquals(80, board.rows().get(0).totalTenths());
        assertEquals(2, board.lastSeq());
    }

    @Test
    void anOlderEventArrivingLateIsIgnored() {
        RankingBoard board = new RankingBoard();
        board.apply(event(5, 90));
        assertFalse(board.apply(event(4, 10)));
        assertEquals(90, board.rows().get(0).totalTenths());
    }

    @Test
    void aGapInSequenceNumbersIsCounted() {
        RankingBoard board = new RankingBoard();
        board.apply(event(1, 10));
        board.apply(event(4, 40));
        assertEquals(2, board.missedEvents());
    }
}
