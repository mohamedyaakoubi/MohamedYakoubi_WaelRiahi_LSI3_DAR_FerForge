package tn.fss.ferforge.projector;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.messaging.RankingEvent;

/** F6 and F19: the board shows the newest ranking and ignores late or doubled events. */
class RankingBoardTest {

    private static RankingEvent event(long seq, int teamAverage) {
        return new RankingEvent(seq, "R1", 300, List.of(new RankingEvent.Row("team-a", "Team A", teamAverage, 1)));
    }

    @Test
    void theNewestEventIsShownWithItsRoundAndMaximum() {
        RankingBoard board = new RankingBoard();
        assertTrue(board.apply(event(1, 70)));
        assertTrue(board.apply(event(2, 80)));
        assertEquals(80, board.rows().get(0).averageTenths());
        assertEquals(2, board.lastSeq());
        assertEquals("R1", board.roundId());
        assertEquals(300, board.maxTenths());
    }

    @Test
    void anOlderOrDoubledEventIsIgnored() {
        RankingBoard board = new RankingBoard();
        board.apply(event(5, 90));
        assertFalse(board.apply(event(4, 10)));
        assertFalse(board.apply(event(5, 10)));
        assertEquals(90, board.rows().get(0).averageTenths());
    }

    @Test
    void aJumpInNumbersIsNormalBecauseNumbersFollowTheRecord() {
        RankingBoard board = new RankingBoard();
        board.apply(event(1, 10));
        assertTrue(board.apply(event(9, 40)));
        assertEquals(40, board.rows().get(0).averageTenths());
    }

    @Test
    void anEmptyBoardShowsNothing() {
        RankingBoard board = new RankingBoard();
        assertEquals(List.of(), board.rows());
        assertEquals(0, board.maxTenths());
    }
}
