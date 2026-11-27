package tn.fss.ferforge.server.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.security.KeyPair;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
        assertEquals(75, published.get(0).rows().get(0).averageTenths());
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
    void theLowestAndHighestMarksAreAccepted() {
        assertTrue(scoring.submit(score("s-1", "team-A", 0)).accepted());
        assertTrue(scoring.submit(score("s-2", "team-A", Scoring.MAX_TENTHS)).accepted());
    }

    @Test
    void theRecordHoldsTheWholeSignedScore() {
        SignedScore sent = score("s-1", "team-A", 75);
        scoring.submit(sent);
        Journal.Entry entry = journal.entries().get(0);
        assertEquals("score", entry.type());
        Map<String, Object> payload = entry.payload();
        assertEquals("s-1", payload.get("scoreId"));
        assertEquals("R1", payload.get("roundId"));
        assertEquals("team-A", payload.get("teamId"));
        assertEquals("judge-1", payload.get("judgeId"));
        assertEquals(75, payload.get("tenths"));
        assertEquals(round.nonce(), payload.get("nonce"));
        assertEquals(Base64.getEncoder().encodeToString(sent.signature()), payload.get("signature"));
    }

    @Test
    void theRankingPutsTheBestAverageFirst() {
        scoring.submit(score("s-1", "team-A", 50));
        scoring.submit(score("s-2", "team-B", 90));
        assertEquals(List.of("team-B", "team-A"), teamOrder(published.get(published.size() - 1)));
    }

    @Test
    void equalAveragesAreOrderedByTeamName() throws Exception {
        Round reversed = Round.open("R1", List.of("team-B", "team-A"), 600, clock);
        var judges = new JudgeRegistry(Map.of("CODE-1", "judge-1"));
        judges.enroll("CODE-1", Ed25519Keys.encodePublic(judgeKeys.getPublic()), "Judge One");
        List<RankingEvent> events = new ArrayList<>();
        Scoring other = new Scoring(reversed, judges, journal, clock, serverKeys.getPrivate(), events::add);
        other.submit(ScorePayload.sign(judgeKeys.getPrivate(), "t-1", "R1", "team-B", "judge-1", 60, reversed.nonce()));
        other.submit(ScorePayload.sign(judgeKeys.getPrivate(), "t-2", "R1", "team-A", "judge-1", 60, reversed.nonce()));
        assertEquals(List.of("team-A", "team-B"), teamOrder(events.get(events.size() - 1)));
    }

    @Test
    void rankingEventsAreNumberedInOrderAndADuplicatePublishesNothing() {
        scoring.submit(score("s-1", "team-A", 10));
        scoring.submit(score("s-1", "team-A", 10));
        scoring.submit(score("s-2", "team-B", 20));
        assertEquals(List.of(1L, 2L), published.stream().map(RankingEvent::seq).toList());
    }

    @Test
    void aMalformedScoreIsRefusedBeforeAnyLookup() {
        String nonce = round.nonce();
        byte[] sig = score("s-1", "team-A", 75).signature();
        String tooLong = "x".repeat(Scoring.MAX_FIELD_LENGTH + 1);
        Map<String, SignedScore> cases = new LinkedHashMap<>();
        cases.put("no score at all", null);
        cases.put("no id", new SignedScore(null, "R1", "team-A", "judge-1", 75, nonce, sig));
        cases.put("id with a separator", new SignedScore("s|1", "R1", "team-A", "judge-1", 75, nonce, sig));
        cases.put("id too long", new SignedScore(tooLong, "R1", "team-A", "judge-1", 75, nonce, sig));
        cases.put("no round", new SignedScore("s-1", null, "team-A", "judge-1", 75, nonce, sig));
        cases.put("round too long", new SignedScore("s-1", tooLong, "team-A", "judge-1", 75, nonce, sig));
        cases.put("no team", new SignedScore("s-1", "R1", null, "judge-1", 75, nonce, sig));
        cases.put("team too long", new SignedScore("s-1", "R1", tooLong, "judge-1", 75, nonce, sig));
        cases.put("no judge", new SignedScore("s-1", "R1", "team-A", null, 75, nonce, sig));
        cases.put("judge too long", new SignedScore("s-1", "R1", "team-A", tooLong, 75, nonce, sig));
        cases.put("no nonce", new SignedScore("s-1", "R1", "team-A", "judge-1", 75, null, sig));
        cases.put("nonce too long", new SignedScore("s-1", "R1", "team-A", "judge-1", 75, tooLong, sig));
        cases.put("no signature", new SignedScore("s-1", "R1", "team-A", "judge-1", 75, nonce, null));
        cases.put("short signature", new SignedScore("s-1", "R1", "team-A", "judge-1", 75, nonce, Arrays.copyOf(sig, 63)));
        cases.forEach((name, sent) -> {
            Receipt receipt = scoring.submit(sent);
            assertFalse(receipt.accepted(), name);
            assertEquals("malformed score", receipt.reason(), name);
            assertEquals("", receipt.scoreId(), name);
        });
        assertEquals(0, journal.size());
        assertTrue(published.isEmpty());
    }

    @Test
    void fieldsExactlyAtTheLengthLimitAreNotMalformed() {
        String atLimit = "x".repeat(Scoring.MAX_FIELD_LENGTH);
        assertTrue(scoring.submit(score(atLimit, "team-A", 75)).accepted());
        SignedScore longJudge = ScorePayload.sign(judgeKeys.getPrivate(), "s-2", "R1", "team-A", atLimit, 75, round.nonce());
        assertEquals("unknown judge", scoring.submit(longJudge).reason());
    }

    @Test
    void aBrokerFailureDoesNotLoseTheScore() throws Exception {
        var judges = new JudgeRegistry(Map.of("CODE-1", "judge-1"));
        judges.enroll("CODE-1", Ed25519Keys.encodePublic(judgeKeys.getPublic()), "Judge One");
        Scoring brokerDown = new Scoring(round, judges, journal, clock, serverKeys.getPrivate(), event -> {
            throw new IllegalStateException("broker down");
        });
        Receipt receipt = brokerDown.submit(score("s-1", "team-A", 75));
        assertTrue(receipt.accepted());
        assertEquals(1, journal.size());
    }

    /** The server restarts: the record is reopened and the rules are built again from it. */
    private Scoring restart(List<RankingEvent> events) throws Exception {
        journal.close();
        journal = Journal.open(dir.resolve("journal.jsonl"));
        Round reopened = Round.open("R1", List.of("team-A", "team-B"), 600, clock);
        var judges = new JudgeRegistry(Map.of("CODE-1", "judge-1"));
        judges.enroll("CODE-1", Ed25519Keys.encodePublic(judgeKeys.getPublic()), "Judge One");
        round = reopened;
        return new Scoring(reopened, judges, journal, clock, serverKeys.getPrivate(), events::add);
    }

    @Test
    void aRestartKeepsTheRankingAndTheEventNumbers() throws Exception {
        scoring.submit(score("s-1", "team-A", 50));
        scoring.submit(score("s-2", "team-B", 90));
        List<RankingEvent> after = new ArrayList<>();
        Scoring restarted = restart(after);
        restarted.submit(score("s-3", "team-A", 70));
        RankingEvent last = after.get(after.size() - 1);
        assertEquals(3, last.seq());
        RankingEvent.Row teamA = last.rows().stream().filter(r -> r.teamId().equals("team-A")).findFirst().orElseThrow();
        RankingEvent.Row teamB = last.rows().stream().filter(r -> r.teamId().equals("team-B")).findFirst().orElseThrow();
        assertEquals(60, teamA.averageTenths()); // (50 + 70) / 2
        assertEquals(2, teamA.count());
        assertEquals(90, teamB.averageTenths());
        assertEquals(1, teamB.count());
    }

    @Test
    void aScoreResentAfterARestartGetsItsFirstReceiptAndCountsOnce() throws Exception {
        SignedScore sent = score("s-1", "team-A", 75);
        Receipt first = scoring.submit(sent);
        List<RankingEvent> after = new ArrayList<>();
        Receipt again = restart(after).submit(sent);
        assertTrue(again.accepted());
        assertEquals(first.position(), again.position());
        assertEquals(first.recordHash(), again.recordHash());
        assertEquals(first.serverReceivedMillis(), again.serverReceivedMillis());
        assertArrayEquals(first.serverSignature(), again.serverSignature());
        assertEquals(1, journal.size());
        assertTrue(after.isEmpty());
    }

    @Test
    void scoresOfAnotherRoundDoNotCountButTheirIdsStayUsed() throws Exception {
        scoring.submit(score("s-1", "team-A", 75));
        journal.close();
        journal = Journal.open(dir.resolve("journal.jsonl"));
        Round next = Round.open("R2", List.of("team-A", "team-B"), 600, clock);
        var judges = new JudgeRegistry(Map.of("CODE-1", "judge-1"));
        judges.enroll("CODE-1", Ed25519Keys.encodePublic(judgeKeys.getPublic()), "Judge One");
        List<RankingEvent> events = new ArrayList<>();
        Scoring second = new Scoring(next, judges, journal, clock, serverKeys.getPrivate(), events::add);
        second.submit(ScorePayload.sign(judgeKeys.getPrivate(), "s-2", "R2", "team-B", "judge-1", 40, next.nonce()));
        RankingEvent.Row teamA = events.get(0).rows().stream().filter(r -> r.teamId().equals("team-A")).findFirst().orElseThrow();
        assertEquals(0, teamA.count());
        SignedScore reused = ScorePayload.sign(judgeKeys.getPrivate(), "s-1", "R2", "team-A", "judge-1", 60, next.nonce());
        assertEquals("score id already used with other content", second.submit(reused).reason());
    }

    private static List<String> teamOrder(RankingEvent event) {
        return event.rows().stream().map(RankingEvent.Row::teamId).toList();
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
        long total = published.get(published.size() - 1).rows().stream().mapToLong(r -> (long) r.averageTenths() * r.count()).sum();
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
