package tn.fss.ferforge.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.rmi.ConnectException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.dto.Receipt;
import tn.fss.ferforge.common.dto.RoundView;

/** Calls to the score server (threat model T65; failure rows of slice S9). */
class ServerLinkTest {

    private static final Duration LONG = Duration.ofSeconds(20);

    private long now = 5_000_000_000L;
    private volatile int lookups;
    private final FakeScoreService service = new FakeScoreService();

    private ServerLink link(Duration limit) {
        return new ServerLink(() -> {
            lookups++;
            return service;
        }, limit, () -> now);
    }

    private static String refusal(ServerLink link) {
        return assertThrows(ServerLink.Unavailable.class, () -> link.round("main")).getMessage();
    }

    @Test
    void theRoundViewIsKeptForOneSecond() throws Exception {
        ServerLink link = link(LONG);
        RoundView first = link.round("main");
        now += ServerLink.ROUND_KEPT_NANOS - 1;
        assertSame(first, link.round("main"));
        assertEquals(1, service.rounds.get());
        now += 1;
        link.round("main");
        assertEquals(2, service.rounds.get());
        assertEquals(1, lookups);
    }

    @Test
    void aSubmissionMakesTheNextRoundViewFresh() throws Exception {
        ServerLink link = link(LONG);
        link.round("main");
        service.receipt = Receipt.rejected("s", "round closed");
        assertSame(service.receipt, link.submit("main", null));
        link.round("main");
        assertEquals(2, service.rounds.get());
    }

    @Test
    void afterAFailureTheServiceIsLookedUpAgain() throws Exception {
        ServerLink link = link(LONG);
        link.round("main");
        now += ServerLink.ROUND_KEPT_NANOS;
        service.failure = new ConnectException("secret-host refused");
        assertEquals("the score server cannot be reached; try again", refusal(link));
        service.failure = null;
        link.round("main");
        assertEquals(2, lookups);
    }

    @Test
    void aFailedCallGivesItsPlaceBack() {
        ServerLink link = new ServerLink(() -> {
            throw new ConnectException("no registry");
        }, LONG, () -> now);
        for (int i = 0; i < ServerLink.MAX_CALLS + 1; i++) {
            assertTrue(refusal(link).contains("cannot be reached"));
        }
    }

    @Test
    void aHungServerHoldsAtMostEightCallsAndThenTheAnswerIsBusy() throws Exception {
        ServerLink link = link(Duration.ofMillis(200));
        service.hang = new CountDownLatch(1);
        List<String> reasons = Collections.synchronizedList(new ArrayList<>());
        List<Thread> callers = new ArrayList<>();
        for (int i = 0; i < ServerLink.MAX_CALLS; i++) {
            callers.add(Thread.ofVirtual().start(() -> reasons.add(refusal(link))));
        }
        for (Thread caller : callers) {
            assertTrue(caller.join(Duration.ofSeconds(10)), "each caller is let go at the time limit");
        }
        assertEquals(Collections.nCopies(ServerLink.MAX_CALLS, "the score server cannot be reached; try again"), reasons);
        assertTrue(refusal(link).contains("busy"), "the hung calls still hold their places");
        service.hang.countDown();
        long end = System.nanoTime() + 10_000_000_000L;
        boolean back = false;
        while (!back && System.nanoTime() < end) {
            try {
                link.round("main");
                back = true;
            } catch (ServerLink.Unavailable e) {
                Thread.sleep(5);
            }
        }
        assertTrue(back, "places come back when the calls end");
    }

    @Test
    void anInterruptedCallerStaysInterrupted() {
        service.hang = new CountDownLatch(1);
        Thread.currentThread().interrupt();
        assertTrue(refusal(link(LONG)).contains("stopping"));
        assertTrue(Thread.interrupted());
        service.hang.countDown();
    }
}
