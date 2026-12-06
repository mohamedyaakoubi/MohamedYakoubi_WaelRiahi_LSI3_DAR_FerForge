package tn.fss.ferforge.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.messaging.RankingEvent;

/** Sequence numbers and catch-up for browsers (design F6). */
class RankingFeedTest {

    static String event(long seq) {
        return new RankingEvent(seq, "R1", 300, List.of(new RankingEvent.Row("team-01", "Team 1", 185, 2))).toJson();
    }

    private final RankingFeed feed = new RankingFeed();

    @Test
    void oldRepeatedAndBrokenEventsAreDropped() {
        assertEquals(Optional.empty(), feed.latest());
        assertEquals(Optional.of(event(5)), feed.accept(event(5)));
        assertTrue(feed.accept(event(5)).isEmpty());
        assertTrue(feed.accept(event(4)).isEmpty());
        assertTrue(feed.accept("not json").isEmpty());
        assertTrue(feed.accept("{\"type\":\"presence\"}").isEmpty());
        assertEquals(Optional.of(event(6)), feed.accept(event(6)));
        assertEquals(Optional.of(event(6)), feed.latest());
    }

    @Test
    void aFieldTheGatewayDoesNotKnowNeverReachesABrowser() {
        String leaking = event(5).replace("\"count\":2", "\"count\":2,\"judgeId\":\"rev-1\"").replaceFirst("\\{", "{\"judge\":\"rev-1\",");
        assertTrue(leaking.contains("rev-1"));
        assertEquals(Optional.of(event(5)), feed.accept(leaking));
    }

    @Test
    void aBrowserGetsEverythingAfterItsNumber() {
        for (long seq : new long[] {3, 7, 9}) {
            feed.accept(event(seq));
        }
        assertEquals(List.of(event(3), event(7), event(9)), feed.after(0, 3));
        assertEquals(List.of(event(7), event(9)), feed.after(3, 3));
        assertEquals(List.of(), feed.after(9, 3));
        assertEquals(List.of(event(9)), feed.after(0, 2), "too many: the newest alone carries the whole ranking");
    }

    @Test
    void theFeedIsBounded() {
        for (long seq = 1; seq <= RankingFeed.KEEP + 1; seq++) {
            feed.accept(event(seq));
        }
        List<String> all = feed.after(0, 1_000);
        assertEquals(RankingFeed.KEEP, all.size());
        assertEquals(event(2), all.get(0));
    }
}
