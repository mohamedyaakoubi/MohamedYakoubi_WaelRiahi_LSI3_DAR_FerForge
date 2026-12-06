package tn.fss.ferforge.gateway;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import tn.fss.ferforge.messaging.RankingEvent;

/**
 * The last rankings the gateway received from the JMS topic, with their sequence numbers (design
 * F6). An event whose number is not above the last one is dropped (a replay from the broker after a
 * reconnect, ADR 0013). A browser that missed events asks for everything after the last number it
 * saw; each event carries the whole ranking, so when the number asked for is older than what is
 * kept, the kept events still bring the browser up to date. Events are written again from the parsed
 * {@link RankingEvent}, so only its known fields ever reach a browser (threat model T61).
 */
final class RankingFeed {

    static final int KEEP = 64;

    private record Kept(long seq, String json) {}

    private final Deque<Kept> kept = new ArrayDeque<>();

    /** Adds an event from the topic; returns its browser form, or empty if it is old or not a ranking. */
    synchronized Optional<String> accept(String json) {
        RankingEvent event;
        try {
            event = RankingEvent.fromJson(json);
        } catch (RuntimeException e) {
            return Optional.empty(); // a broken message changes nothing; the next one carries the full ranking
        }
        if (!kept.isEmpty() && event.seq() <= kept.peekLast().seq()) {
            return Optional.empty();
        }
        String out = event.toJson();
        kept.addLast(new Kept(event.seq(), out));
        while (kept.size() > KEEP) {
            kept.removeFirst();
        }
        return Optional.of(out);
    }

    /**
     * Every kept event numbered above {@code seq}, oldest first. When there are more than
     * {@code most}, only the newest is returned: it alone carries the whole current ranking, and a
     * catch-up never fills a connection's queue (threat model T64).
     */
    synchronized List<String> after(long seq, int most) {
        List<String> out = new ArrayList<>();
        for (Kept k : kept) {
            if (k.seq() > seq) {
                out.add(k.json());
            }
        }
        return out.size() > most ? List.of(out.get(out.size() - 1)) : out;
    }

    synchronized Optional<String> latest() {
        return kept.isEmpty() ? Optional.empty() : Optional.of(kept.peekLast().json());
    }

    synchronized long lastSeq() {
        return kept.isEmpty() ? 0 : kept.peekLast().seq();
    }
}
