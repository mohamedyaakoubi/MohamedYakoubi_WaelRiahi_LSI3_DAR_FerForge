package tn.fss.ferforge.server.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.security.KeyPair;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.messaging.RankingEvent;

/** F4, F5 and the S1 failure rows: many judges at once, and a close in the middle of their sends. */
class ScoringConcurrencyTest {

    @TempDir
    Path dir;

    private EngineFixture f;
    private KeyPair judge1;

    @BeforeEach
    void setUp() throws Exception {
        f = new EngineFixture(dir).organizer().event(EngineFixture.peerGrid());
        judge1 = f.judge("judge-1");
        f.openRound("R1", 600);
    }

    @AfterEach
    void tearDown() throws Exception {
        f.close();
    }

    private SignedScore eval(String scoreId, String team) {
        return f.evaluation(judge1, "judge-1", scoreId, team, EngineFixture.middleMarks(), EngineFixture.goodWords());
    }

    @Test
    void manyJudgesAtOnceLoseNothingAndCountNothingTwice() throws Exception {
        int judges = 12;
        String[] ids = new String[judges];
        for (int i = 0; i < judges; i++) {
            ids[i] = "j-" + i;
        }
        Map<String, String> codes = f.issue(ids);
        List<KeyPair> keys = new ArrayList<>();
        for (String id : ids) {
            keys.add(f.enroll(id, codes.get(id)));
        }
        ExecutorService pool = Executors.newFixedThreadPool(judges);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        int before = f.journal.size();
        for (int i = 0; i < judges; i++) {
            final int n = i;
            futures.add(pool.submit(() -> {
                start.await();
                for (String team : List.of("team-a", "team-b", "team-c")) {
                    SignedScore s = f.evaluation(keys.get(n), ids[n], "e-" + n + "-" + team, team,
                            EngineFixture.middleMarks(), EngineFixture.goodWords());
                    f.engine.submit(s); // every evaluation is sent twice, as a flaky network would do
                    f.engine.submit(s);
                }
                return null;
            }));
        }
        start.countDown();
        for (Future<?> future : futures) {
            future.get();
        }
        pool.shutdown();
        assertEquals(before + judges * 3, f.journal.size());
        assertEquals(judges * 3, f.lastRanking().rows().stream().mapToInt(RankingEvent.Row::count).sum());
    }

    @Test
    void noEvaluationIsAcceptedOnceTheCloseHasPassed() throws Exception {
        int judges = 8;
        String[] ids = new String[judges];
        for (int i = 0; i < judges; i++) {
            ids[i] = "c-" + i;
        }
        Map<String, String> codes = f.issue(ids);
        List<KeyPair> keys = new ArrayList<>();
        for (String id : ids) {
            keys.add(f.enroll(id, codes.get(id)));
        }
        AtomicInteger acceptedAfterClose = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(judges);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < judges; i++) {
            final int n = i;
            futures.add(pool.submit(() -> {
                go.await();
                for (String team : List.of("team-a", "team-b", "team-c")) {
                    SignedScore s = f.evaluation(keys.get(n), ids[n], "k-" + n + "-" + team, team,
                            EngineFixture.middleMarks(), EngineFixture.goodWords());
                    boolean closedBefore = !f.engine.roundView().open();
                    if (closedBefore && f.engine.submit(s).accepted()) {
                        acceptedAfterClose.incrementAndGet();
                    } else if (!closedBefore) {
                        f.engine.submit(s);
                    }
                }
                return null;
            }));
        }
        go.countDown();
        f.clock.advanceSeconds(600); // the round closes while evaluations are in flight
        for (Future<?> future : futures) {
            future.get();
        }
        pool.shutdown();
        assertEquals(0, acceptedAfterClose.get());
    }
}
