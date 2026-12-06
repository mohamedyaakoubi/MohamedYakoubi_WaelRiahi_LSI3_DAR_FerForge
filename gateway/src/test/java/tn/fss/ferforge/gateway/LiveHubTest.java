package tn.fss.ferforge.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The browsers' connections and their limits (design F6; threat model T64). */
class LiveHubTest {

    private static final String LIVE = "{\"live\":true,\"type\":\"status\"}";
    private static final String RECONNECTING = "{\"live\":false,\"type\":\"status\"}";

    /** A browser that reads at once, or a slow one that keeps every write waiting. */
    private static final class FakeClient implements LiveHub.Client {
        final String address;
        final boolean slow;
        final List<String> got = new ArrayList<>();
        final Deque<Runnable> unfinished = new ArrayDeque<>();
        int closeCode;
        int closes;

        FakeClient(String address, boolean slow) {
            this.address = address;
            this.slow = slow;
        }

        @Override
        public String address() {
            return address;
        }

        @Override
        public void send(String text, Runnable done) {
            got.add(text);
            if (slow) {
                unfinished.add(done);
            } else {
                done.run();
            }
        }

        @Override
        public void close(int code, String reason) {
            closeCode = code;
            closes++;
        }
    }

    private long now = 77_000_000_000L;
    private final RankingFeed feed = new RankingFeed();
    private final LiveHub hub = new LiveHub(feed, () -> now);

    private FakeClient open(String address, long after) {
        FakeClient c = new FakeClient(address, false);
        assertTrue(hub.open(c, after));
        return c;
    }

    private void ranking(long seq) {
        hub.publish(feed.accept(RankingFeedTest.event(seq)).orElseThrow());
    }

    @Test
    void aNewConnectionGetsTheStateAndWhatItMissedThenEachNewRanking() {
        ranking(1);
        ranking(2);
        hub.status(true);
        FakeClient c = open("a", 1);
        assertEquals(List.of(LIVE, RankingFeedTest.event(2)), c.got);
        ranking(3);
        assertEquals(List.of(LIVE, RankingFeedTest.event(2), RankingFeedTest.event(3)), c.got);
    }

    @Test
    void browsersAreToldWhenTheBrokerIsLostAndBack() {
        FakeClient c = open("a", 0);
        hub.status(true);
        hub.status(false);
        assertEquals(List.of(RECONNECTING, LIVE, RECONNECTING), c.got);
        assertEquals(List.of(RECONNECTING), open("b", 0).got);
    }

    @Test
    void aBrowserMayAskAgainForWhatItMissed() {
        FakeClient c = open("a", 0);
        ranking(4);
        hub.message(c, "{\"after\":3}");
        assertEquals(List.of(RECONNECTING, RankingFeedTest.event(4), RankingFeedTest.event(4)), c.got);
        hub.message(c, "{\"after\":4}");
        hub.message(c, "hello");
        assertEquals(3, c.got.size());
        assertEquals(0L, LiveHub.afterOf("{\"after\":0}"));
        assertEquals(5_000_000_000L, LiveHub.afterOf("{\"after\":5000000000}"));
        for (String other : new String[] {"", "x", "{}", "{\"after\":-1}", "{\"after\":1.5}", "{\"after\":\"1\"}", "{\"after\":1,\"b\":2}"}) {
            assertNull(LiveHub.afterOf(other), other);
        }
    }

    @Test
    void oneAddressHasAtMost150Connections() {
        List<FakeClient> all = new ArrayList<>();
        for (int i = 0; i < LiveHub.MAX_PER_ADDRESS; i++) {
            all.add(open("a", 0));
        }
        FakeClient extra = new FakeClient("a", false);
        assertFalse(hub.open(extra, 0));
        assertEquals(LiveHub.TRY_AGAIN_LATER, extra.closeCode);
        hub.closed(extra); // the library reports the end of the refused one too: it frees nothing
        assertFalse(hub.open(new FakeClient("a", false), 0));
        open("b", 0);
        hub.closed(all.get(0));
        hub.closed(all.get(0));
        open("a", 0);
        assertFalse(hub.open(new FakeClient("a", false), 0), "one end frees one place, once");
    }

    @Test
    void allAddressesTogetherHaveAtMost500() {
        for (int i = 0; i < LiveHub.MAX_TOTAL; i++) {
            open("a" + i, 0);
        }
        assertFalse(hub.open(new FakeClient("new", false), 0));
        assertEquals(LiveHub.MAX_TOTAL, hub.connections());
    }

    @Test
    void aMessageOver256CharactersClosesTheConnection() {
        FakeClient c = open("a", 0);
        hub.message(c, "x".repeat(LiveHub.MAX_MESSAGE));
        assertEquals(0, c.closes);
        hub.message(c, "x".repeat(LiveHub.MAX_MESSAGE + 1));
        assertEquals(LiveHub.TOO_BIG, c.closeCode);
        assertEquals(0, hub.connections());
        hub.message(c, "x");
        assertEquals(1, c.closes);
    }

    @Test
    void moreThan20MessagesIn10SecondsCloseTheConnection() {
        FakeClient c = open("a", 0);
        for (int window = 0; window < 2; window++) {
            for (int i = 0; i < LiveHub.MAX_MESSAGES; i++) {
                hub.message(c, "x");
            }
            now += LiveHub.MESSAGE_WINDOW_NANOS;
        }
        assertEquals(0, c.closes, "20 in each window is allowed");
        for (int i = 0; i < LiveHub.MAX_MESSAGES; i++) {
            hub.message(c, "x");
        }
        now += LiveHub.MESSAGE_WINDOW_NANOS - 1;
        hub.message(c, "x");
        assertEquals(LiveHub.POLICY_VIOLATION, c.closeCode);
    }

    @Test
    void aSlowReaderIsClosedAndHoldsNobodyUp() {
        FakeClient slow = new FakeClient("s", true);
        hub.open(slow, 0);
        FakeClient fast = open("f", 0);
        for (int seq = 1; seq <= LiveHub.MAX_QUEUE; seq++) {
            ranking(seq);
        }
        assertEquals(1, slow.got.size(), "one write at a time");
        assertEquals(2, hub.connections());
        ranking(LiveHub.MAX_QUEUE + 1);
        assertEquals(1, hub.connections());
        assertEquals(0, slow.closes, "closed once its write ends");
        slow.unfinished.poll().run();
        assertEquals(LiveHub.TRY_AGAIN_LATER, slow.closeCode);
        assertEquals(1, slow.closes);
        assertEquals(1, slow.got.size());
        assertEquals(LiveHub.MAX_QUEUE + 2, fast.got.size());
        open("s", 0);
    }

    @Test
    void aDroppedConnectionGivesItsPlaceBackOnce() {
        for (int i = 0; i < LiveHub.MAX_PER_ADDRESS; i++) {
            FakeClient c = open("a", 0);
            hub.message(c, "x".repeat(LiveHub.MAX_MESSAGE + 1));
            hub.closed(c); // the library reports the end as well
        }
        assertEquals(0, hub.trackedAddresses(), "nothing is kept for an address without a connection");
        for (int i = 0; i < LiveHub.MAX_PER_ADDRESS; i++) {
            open("a", 0);
        }
        assertEquals(1, hub.trackedAddresses());
        assertFalse(hub.open(new FakeClient("a", false), 0));
    }

    @Test
    void waitingEventsLeaveInOrderAndNoneAfterTheEnd() {
        FakeClient c = new FakeClient("s", true);
        hub.open(c, 0);
        ranking(1);
        ranking(2);
        c.unfinished.poll().run();
        assertEquals(List.of(RECONNECTING, RankingFeedTest.event(1)), c.got);
        hub.closed(c);
        c.unfinished.poll().run();
        assertEquals(2, c.got.size());
    }

    @Test
    void theLongestCatchUpFitsTheQueue() {
        for (int seq = 1; seq < LiveHub.MAX_QUEUE; seq++) {
            ranking(seq);
        }
        FakeClient c = new FakeClient("s", true);
        assertTrue(hub.open(c, 0));
        ranking(LiveHub.MAX_QUEUE);
        assertEquals(1, hub.connections(), "15 missed and 1 new still fit");
    }
}
