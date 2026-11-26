package tn.fss.ferforge.server.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.security.KeyPair;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.Receipt;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.common.score.ScorePayload;
import tn.fss.ferforge.messaging.RankingEvent;

/** F4, F5, F10, threat model T2 and T6: what the server accepts, refuses and counts. */
class ScoringTest {

    @TempDir
    Path dir;

    private final FakeClock clock = new FakeClock();
    private final KeyPair judgeKeys = Ed25519Keys.generate();
    private final KeyPair serverKeys = Ed25519Keys.generate();
    private final List<RankingEvent> published = new CopyOnWriteArrayList<>();
    private Journal journal;
    private Round round;
    private Scoring scoring;

    @BeforeEach
    void setUp() throws Exception {
        journal = Journal.open(dir.resolve("journal.jsonl"));
        round = Round.open("R1", List.of("team-A", "team-B"), 600, clock);
        var judges = new JudgeRegistry(java.util.Map.of("CODE-1", "judge-1"));
        judges.enroll("CODE-1", Ed25519Keys.encodePublic(judgeKeys.getPublic()), "Judge One");
        scoring = new Scoring(round, judges, journal, clock, serverKeys.getPrivate(), published::add);
    }

    @AfterEach
    void tearDown() throws Exception {
        journal.close();
    }

    private SignedScore score(String id, String team, int tenths) {
        return ScorePayload.sign(judgeKeys.getPrivate(), id, "R1", team, "judge-1", tenths, round.nonce());
    }

    @Test
    void aValidScoreIsAcceptedRecordedAndPublished() {
        Receipt receipt = scoring.submit(score("s-1", "team-A", 75));
        assertTrue(receipt.accepted());
        assertEquals(0, receipt.position());
        assertEquals(journal.headHash(), receipt.recordHash());
        assertTrue(Ed25519Keys.verify(Ed25519Keys.encodePublic(serverKeys.getPublic()),
                Receipt.signedBytes("s-1", 0, receipt.recordHash()), receipt.serverSignature()));
        assertEquals(1, published.size());
        assertEquals(75, published.get(0).rows().get(0).totalTenths());
    }

    @Test
    void aScoreAfterTheCloseIsRefusedEvenIfTheDateIsSetBack() {
        clock.advanceSeconds(600);
        clock.changeSystemDateByHours(-1);
        Receipt receipt = scoring.submit(score("s-1", "team-A", 75));
        assertFalse(receipt.accepted());
        assertEquals("round closed", receipt.reason());
        assertEquals(0, journal.size());
    }

    @Test
    void theSameScoreSentTwiceCountsOnce() {
        Receipt first = scoring.submit(score("s-1", "team-A", 75));
        Receipt second = scoring.submit(score("s-1", "team-A", 75));
        assertEquals(first, second);
        assertEquals(1, journal.size());
        assertEquals(1, published.size());
    }

    @Test
    void aReusedIdWithAnotherMarkIsRefused() {
        scoring.submit(score("s-1", "team-A", 75));
        Receipt receipt = scoring.submit(score("s-1", "team-A", 95));
        assertFalse(receipt.accepted());
        assertEquals("score id already used with other content", receipt.reason());
    }

    @Test
    void aScoreForAnotherRoundOrNonceIsRefused() {
        SignedScore wrongRound = ScorePayload.sign(judgeKeys.getPrivate(), "s-1", "R0", "team-A", "judge-1", 75, round.nonce());
        SignedScore wrongNonce = ScorePayload.sign(judgeKeys.getPrivate(), "s-2", "R1", "team-A", "judge-1", 75, "old-nonce");
        assertEquals("wrong round", scoring.submit(wrongRound).reason());
        assertEquals("wrong round nonce", scoring.submit(wrongNonce).reason());
    }

    @Test
    void anUnknownTeamOrJudgeIsRefused() {
        SignedScore unknownJudge = ScorePayload.sign(judgeKeys.getPrivate(), "s-1", "R1", "team-A", "judge-9", 75, round.nonce());
        assertEquals("unknown team", scoring.submit(score("s-2", "team-Z", 75)).reason());
        assertEquals("unknown judge", scoring.submit(unknownJudge).reason());
    }

    @Test
    void aScoreSignedByAnotherKeyIsRefused() {
        KeyPair stranger = Ed25519Keys.generate();
        SignedScore forged = ScorePayload.sign(stranger.getPrivate(), "s-1", "R1", "team-A", "judge-1", 75, round.nonce());
        assertEquals("bad signature", scoring.submit(forged).reason());
        assertEquals(0, journal.size());
    }

    @Test
    void aMarkOutOfRangeIsRefused() {
        assertEquals("mark out of range", scoring.submit(score("s-1", "team-A", 101)).reason());
        assertEquals("mark out of range", scoring.submit(score("s-2", "team-A", -1)).reason());
    }

    @Test
    void manyJudgesAtOnceLoseNothingAndCountNothingTwice() throws Exception {
        int threads = 16;
        int perThread = 50;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            final int thread = t;
            futures.add(pool.submit(() -> {
                start.await();
                for (int i = 0; i < perThread; i++) {
                    String team = (i % 2 == 0) ? "team-A" : "team-B";
                    // every score is sent twice, as a flaky network would do
                    SignedScore s = score("s-" + thread + "-" + i, team, 10);
                    scoring.submit(s);
                    scoring.submit(s);
                }
                return null;
            }));
        }
        start.countDown();
        for (Future<?> f : futures) {
            f.get();
        }
        pool.shutdown();
        assertEquals(threads * perThread, journal.size());
        long total = published.get(published.size() - 1).rows().stream().mapToLong(RankingEvent.Row::totalTenths).sum();
        assertEquals(threads * perThread * 10L, total);
    }

    @Test
    void noScoreIsAcceptedOnceTheCloseHasPassed() throws Exception {
        AtomicInteger acceptedAfterClose = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        for (int t = 0; t < 8; t++) {
            final int thread = t;
            futures.add(pool.submit(() -> {
                go.await();
                for (int i = 0; i < 200; i++) {
                    boolean closedBefore = !round.isOpen(clock);
                    Receipt r = scoring.submit(score("c-" + thread + "-" + i, "team-A", 10));
                    if (closedBefore && r.accepted()) {
                        acceptedAfterClose.incrementAndGet();
                    }
                }
                return null;
            }));
        }
        go.countDown();
        clock.advanceSeconds(600); // the round closes while submissions are in flight
        for (Future<?> f : futures) {
            f.get();
        }
        pool.shutdown();
        assertEquals(0, acceptedAfterClose.get());
    }
}
