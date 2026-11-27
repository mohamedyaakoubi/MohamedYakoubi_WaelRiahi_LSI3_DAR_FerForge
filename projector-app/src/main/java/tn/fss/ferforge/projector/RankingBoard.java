package tn.fss.ferforge.projector;

import java.util.List;
import tn.fss.ferforge.messaging.RankingEvent;

/**
 * What the projector shows: the newest ranking by sequence number (design F6, F19). Events can
 * arrive late or twice; an older one is ignored. Numbers follow the record, where most entries
 * (codes, enrollments, extensions) publish no ranking, so a jump in numbers is normal; each event
 * carries the whole ranking, so a skipped one loses nothing.
 */
public final class RankingBoard {

    private long lastSeq;
    private RankingEvent latest;

    /** Returns true when the event changed the board. */
    public synchronized boolean apply(RankingEvent event) {
        if (event.seq() <= lastSeq) {
            return false;
        }
        lastSeq = event.seq();
        latest = event;
        return true;
    }

    public synchronized List<RankingEvent.Row> rows() {
        return latest == null ? List.of() : latest.rows();
    }

    public synchronized String roundId() {
        return latest == null ? "" : latest.roundId();
    }

    public synchronized int maxTenths() {
        return latest == null ? 0 : latest.maxTenths();
    }

    public synchronized long lastSeq() {
        return lastSeq;
    }
}
