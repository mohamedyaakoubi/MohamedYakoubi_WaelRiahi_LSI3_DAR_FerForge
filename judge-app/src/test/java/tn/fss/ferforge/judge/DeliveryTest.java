package tn.fss.ferforge.judge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.rmi.NoSuchObjectException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.crypto.ClientIdentity;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.dto.Receipt;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.common.rmi.ScoreService;

/** F5, N7, ADR 0014, threat model T34 to T36 and the S3 failure rows: the outbox leaves when it can. */
class DeliveryTest {

    @TempDir
    Path dir;

    private final FakeScoreService server = new FakeScoreService();
    private final AtomicInteger lookups = new AtomicInteger();
    private ScoreService lookedUp = server;
    private Outbox outbox;
    private JudgeClient client;
    private Delivery delivery;

    @BeforeEach
    void setUp() throws Exception {
        outbox = Outbox.open(dir.resolve("judge-outbox.json"));
        client = new JudgeClient(server, ClientIdentity.inMemory(), System::nanoTime);
        client.enroll("GOOD-CODE");
        delivery = new Delivery(outbox, server, () -> {
            lookups.incrementAndGet();
            return lookedUp;
        }, client::pinnedServerKey, () -> 0.0);
    }

    private SignedScore add(String team) throws Exception {
        SignedScore score = client.sign(team, Map.of("idea", 20), Feedback.none());
        outbox.add(score, 1);
        return score;
    }

    private Outbox.State state(SignedScore score) {
        return outbox.latest(score.roundId(), score.teamId()).orElseThrow().state();
    }

    @Test
    void aWaitingEvaluationIsSentAndReceivedWithAVerifiedReceipt() throws Exception {
        SignedScore score = add("team-a");
        assertEquals(0, delivery.sendWaiting());
        Outbox.Entry entry = outbox.latest("R1", "team-a").orElseThrow();
        assertEquals(Outbox.State.RECEIVED, entry.state());
        assertEquals(score.scoreId(), entry.receipt().scoreId());
        assertEquals(1, entry.tries());
        assertEquals("", delivery.problem());
    }

    @Test
    void whileTheNetworkIsDownItWaitsLongerEachTimeThenLeaves() throws Exception {
        SignedScore score = add("team-a");
        server.failuresLeft = 7;
        List<Long> waits = new java.util.ArrayList<>();
        for (int i = 0; i < 7; i++) {
            waits.add(delivery.sendWaiting());
            assertEquals(Outbox.State.WAITING, state(score));
        }
        assertEquals(List.of(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 30_000L, 30_000L), waits);
        assertEquals("the server cannot be reached", delivery.problem());
        assertEquals(0, delivery.sendWaiting());
        assertEquals(Outbox.State.RECEIVED, state(score));
        assertEquals(7, lookups.get(), "the service is looked up again after each failure");
    }

    @Test
    void theRandomPartAddsUpToAFifth() {
        Delivery noRandom = new Delivery(outbox, server, () -> server, client::pinnedServerKey, () -> 0.0);
        Delivery fullRandom = new Delivery(outbox, server, () -> server, client::pinnedServerKey, () -> 1.0);
        assertEquals(1_000, noRandom.waitAfter(1));
        assertEquals(1_200, fullRandom.waitAfter(1));
        assertEquals(36_000, fullRandom.waitAfter(40));
    }

    @Test
    void afterAServerRestartTheServiceIsLookedUpAgain() throws Exception {
        SignedScore score = add("team-a");
        server.failuresLeft = 1;
        server.failure = new NoSuchObjectException("no such object in table");
        FakeScoreService restarted = new FakeScoreService(server.keys); // same key file, new remote object
        lookedUp = restarted;
        assertEquals(1_000, delivery.sendWaiting());
        assertEquals("the server restarted; looking it up again", delivery.problem());
        assertEquals(0, delivery.sendWaiting());
        assertEquals(Outbox.State.RECEIVED, state(score));
        assertEquals(1, lookups.get());
        assertTrue(server.submitted.isEmpty(), "the old reference reached nothing");
        assertEquals(List.of(score.scoreId()), restarted.submitted);
    }

    @Test
    void aLostAnswerIsResentAndCountedOnce() throws Exception {
        SignedScore score = add("team-a");
        server.lostAnswersLeft = 1;
        assertEquals(1_000, delivery.sendWaiting());
        assertEquals(Outbox.State.WAITING, state(score));
        assertEquals(0, delivery.sendWaiting());
        assertEquals(Outbox.State.RECEIVED, state(score));
        assertEquals(List.of(score.scoreId(), score.scoreId()), server.submitted, "the same id twice");
        assertEquals(1, server.receipts.size(), "one evaluation on the server");
    }

    @Test
    void aRefusalIsKeptWithItsReasonAndTheNextOneStillLeaves() throws Exception {
        SignedScore first = add("team-a");
        server.refusal = "round closed";
        SignedScore second = add("team-b");
        delivery.sendWaiting();
        assertEquals(Outbox.State.REFUSED, state(first));
        assertEquals("round closed", outbox.latest("R1", "team-a").orElseThrow().reason());
        assertEquals(Outbox.State.REFUSED, state(second));
        assertEquals(2, server.submitted.size());
    }

    @Test
    void aWaitAnswerKeepsTheEvaluationWaitingAndItLeavesLater() throws Exception {
        SignedScore first = add("team-a");
        SignedScore second = add("team-b");
        server.refusal = Receipt.BUSY;
        assertEquals(1_000, delivery.sendWaiting(), "the next pass comes later, as after a failure");
        assertEquals(Outbox.State.WAITING, state(first));
        assertEquals(Outbox.State.WAITING, state(second));
        assertEquals(1, server.submitted.size(), "the pass stops at the first wait answer");
        assertEquals("the server asks to wait: too many calls", delivery.problem());
        assertEquals(0, lookups.get(), "the service answered, so it is not looked up again");
        server.refusal = null;
        assertEquals(0, delivery.sendWaiting());
        assertEquals(Outbox.State.RECEIVED, state(first));
        assertEquals(Outbox.State.RECEIVED, state(second));
    }

    @Test
    void aReceiptThatDoesNotVerifyIsNeverCountedAsReceived() throws Exception {
        SignedScore score = add("team-a");
        server.forgeReceipts = true;
        assertEquals(0, delivery.sendWaiting());
        assertEquals(Outbox.State.UNVERIFIED, state(score));
        assertEquals("the receipt is not signed by the server's key", outbox.latest("R1", "team-a").orElseThrow().reason());
    }

    @Test
    void theOldestLeavesFirstAndAFailureStopsThePass() throws Exception {
        SignedScore first = add("team-a");
        SignedScore second = add("team-b");
        server.lostAnswersLeft = 1;
        delivery.sendWaiting();
        assertEquals(List.of(first.scoreId()), server.submitted, "the second one waits for the next pass");
        delivery.sendWaiting();
        assertEquals(List.of(first.scoreId(), first.scoreId(), second.scoreId()), server.submitted);
        assertEquals(Outbox.State.RECEIVED, state(second));
    }

    @Test
    void theLoopSendsAsSoonAsItIsWoken() throws Exception {
        SignedScore score = add("team-a");
        java.util.concurrent.CountDownLatch passed = new java.util.concurrent.CountDownLatch(1);
        try (DeliveryLoop loop = new DeliveryLoop(delivery, passed::countDown)) {
            loop.wake();
            assertTrue(passed.await(5, TimeUnit.SECONDS));
        }
        assertEquals(Outbox.State.RECEIVED, state(score));
    }

    @Test
    void theLoopPlansTheNextPassAfterAFailure() throws Exception {
        add("team-a");
        server.failuresLeft = 1;
        java.util.concurrent.CountDownLatch passed = new java.util.concurrent.CountDownLatch(1);
        try (DeliveryLoop loop = new DeliveryLoop(delivery, passed::countDown)) {
            long before = System.currentTimeMillis();
            loop.wake();
            assertTrue(passed.await(5, TimeUnit.SECONDS));
            long planned = loop.nextAtMillis();
            assertTrue(planned >= before + 1_000 && planned <= System.currentTimeMillis() + 1_000, "about one second later");
        }
    }

    @Test
    void eachKindOfProblemIsDescribedForTheJudge() {
        assertEquals("the server cannot be reached", Delivery.describe(new javax.naming.CommunicationException("registry down")));
        assertEquals("the outbox could not be saved: disk full", Delivery.describe(new java.io.IOException("disk full")));
        assertEquals("unexpected problem: IllegalStateException", Delivery.describe(new IllegalStateException("x")));
    }

    @Test
    void whenNothingWaitsNoFurtherPassIsPlannedAndTheThreadNeverKeepsTheAppAlive() throws Exception {
        AtomicInteger passes = new AtomicInteger();
        java.util.concurrent.CountDownLatch first = new java.util.concurrent.CountDownLatch(1);
        try (DeliveryLoop loop = new DeliveryLoop(delivery, () -> {
            passes.incrementAndGet();
            first.countDown();
        })) {
            loop.wake();
            assertTrue(first.await(5, TimeUnit.SECONDS));
            Thread.sleep(300);
            assertEquals(1, passes.get(), "one pass, then nothing until something waits");
            assertEquals(0, loop.nextAtMillis());
            var threads = Thread.getAllStackTraces().keySet().stream().filter(t -> t.getName().equals("judge-delivery")).toList();
            assertTrue(!threads.isEmpty() && threads.stream().allMatch(Thread::isDaemon));
        }
    }
}
