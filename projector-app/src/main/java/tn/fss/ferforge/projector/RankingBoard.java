package tn.fss.ferforge.projector;

import java.util.List;
import tn.fss.ferforge.messaging.RankingEvent;

/**
 * What the projector shows: the newest ranking by sequence number. Events can arrive late or out
 * of order; an older one is ignored, and a jump in numbers is counted so the screen can say it
 * missed events (catch-up arrives in slice S3).
 */
public final class RankingBoard {

    private long lastSeq;
    private long missed;
    private List<RankingEvent.Row> rows = List.of();

    /** Returns true when the event changed the board. */
    public synchronized boolean apply(RankingEvent event) {
        if (event.seq() <= lastSeq) {
            return false;
        }
        if (lastSeq > 0 && event.seq() > lastSeq + 1) {
            missed += event.seq() - lastSeq - 1;
        }
        lastSeq = event.seq();
        rows = event.rows();
        return true;
    }

    public synchronized List<RankingEvent.Row> rows() {
        return rows;
    }

    public synchronized long lastSeq() {
        return lastSeq;
    }

    public synchronized long missedEvents() {
        return missed;
    }
}
