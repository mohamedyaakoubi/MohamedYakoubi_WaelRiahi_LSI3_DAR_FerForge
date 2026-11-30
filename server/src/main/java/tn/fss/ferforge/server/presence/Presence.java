package tn.fss.ferforge.server.presence;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Who is here (design F7; threat model T38, T39): each judge's last heartbeat, dated by the
 * server's own monotonic clock. A judge is online while its last heartbeat is at most 6 s old, so
 * two lost packets in a row change nothing. Live state, never written to the record. Every dropped
 * heartbeat is counted by reason, for the organizer (ASVS v5.0.0-16.3.3). Thread-safe.
 */
public final class Presence {

    /** Online while the last heartbeat is at most this old: three heartbeats. */
    public static final long ONLINE_NANOS = 6_000_000_000L;

    /** One judge: online or not, and seconds since the last heartbeat (-1: never seen). */
    public record Row(String judgeId, boolean online, long secondsSinceLastSeen) {}

    private record Seen(long seq, long atNanos) {}

    private final Map<String, Seen> seen = new HashMap<>();
    private final Map<String, Long> dropped = new TreeMap<>();

    /** True when this sequence number is newer than the judge's last one (checked before the signature, which costs more). */
    public synchronized boolean isNew(String judgeId, long seq) {
        Seen last = seen.get(judgeId);
        return last == null || seq > last.seq();
    }

    /** Applies a heartbeat whose signature was checked; an old or repeated number is dropped (T39). */
    public synchronized boolean accept(String judgeId, long seq, long nowNanos) {
        if (!isNew(judgeId, seq)) {
            drop("old or repeated sequence number");
            return false;
        }
        seen.put(judgeId, new Seen(seq, nowNanos));
        return true;
    }

    public synchronized void drop(String reason) {
        dropped.merge(reason, 1L, Long::sum);
    }

    /** One row per enrolled judge, those online first, then by id. */
    public synchronized List<Row> snapshot(Collection<String> judgeIds, long nowNanos) {
        List<Row> rows = new ArrayList<>();
        for (String judgeId : judgeIds) {
            Seen last = seen.get(judgeId);
            if (last == null) {
                rows.add(new Row(judgeId, false, -1));
            } else {
                long age = nowNanos - last.atNanos();
                rows.add(new Row(judgeId, age <= ONLINE_NANOS, age / 1_000_000_000L));
            }
        }
        rows.sort(Comparator.comparing((Row r) -> !r.online()).thenComparing(Row::judgeId));
        return rows;
    }

    /** Dropped heartbeats by reason. */
    public synchronized Map<String, Long> dropped() {
        return Map.copyOf(dropped);
    }
}
