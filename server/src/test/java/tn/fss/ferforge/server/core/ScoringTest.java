package tn.fss.ferforge.server.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.dto.Receipt;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.common.score.ScorePayload;
import tn.fss.ferforge.messaging.RankingEvent;

/** F3, F4, F5, F8, F10 and threat model T2, T6, T13, T25, T26, T29: what the server accepts and counts. */
class ScoringTest {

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
    void aValidEvaluationIsAcceptedRecordedWithoutItsWordsAndPublished() throws Exception {
        Receipt receipt = f.engine.submit(eval("s-1", "team-a"));
        assertTrue(receipt.accepted(), receipt.reason());
        assertTrue(Ed25519Keys.verify(EngineFixture.pub(f.serverKeys),
                Receipt.signedBytes("s-1", receipt.position(), receipt.recordHash()), receipt.serverSignature()));
        Journal.Entry entry = f.journal.entries().get(f.journal.size() - 1);
        assertEquals("score", entry.type());
        assertEquals(Map.of("idea", 20, "code", 15), entry.payload().get("marks"));
        assertEquals(ScorePayload.feedbackHash(EngineFixture.goodWords()), entry.payload().get("feedbackHash"));
        assertFalse(Files.readString(dir.resolve("journal.jsonl"), StandardCharsets.UTF_8).contains("live ranking works"));
        assertEquals(EngineFixture.goodWords(), f.feedback.get("s-1").orElseThrow());
        RankingEvent ranking = f.lastRanking();
        assertEquals(70, ranking.maxTenths()); // 3 + 2 points, bonus 1, deadline 1
        assertEquals(35 + 10, EngineFixture.row(ranking, "team-a").averageTenths()); // marks + deadline point
        assertEquals(1, EngineFixture.row(ranking, "team-a").count());
    }

    @Test
    void aTickedBonusBoxAddsItsPoints() {
        Feedback words = new Feedback(Map.of(), EngineFixture.goodWords().works(), EngineFixture.goodWords().improve(),
                Map.of("extra", "A Docker image is ready to run."));
        assertTrue(f.engine.submit(f.evaluation(judge1, "judge-1", "s-1", "team-a", EngineFixture.middleMarks(), words)).accepted());
        assertEquals(35 + 10 + 10, EngineFixture.row(f.lastRanking(), "team-a").averageTenths());
    }

    @Test
    void aLateTeamGetsNoDeadlinePoint() {
        assertTrue(f.engine.submit(eval("s-1", "team-c")).accepted());
        assertEquals(35, EngineFixture.row(f.lastRanking(), "team-c").averageTenths());
    }

    @Test
    void anEvaluationAfterTheCloseIsRefusedEvenIfTheDateIsSetBack() {
        f.clock.advanceSeconds(600);
        f.clock.changeSystemDateByHours(-1);
        Receipt receipt = f.engine.submit(eval("s-1", "team-a"));
        assertEquals("round closed", receipt.reason());
    }

    @Test
    void theSameEvaluationSentTwiceCountsOnce() {
        SignedScore s = eval("s-1", "team-a");
        Receipt first = f.engine.submit(s);
        int size = f.journal.size();
        assertEquals(first, f.engine.submit(s));
        assertEquals(size, f.journal.size());
    }

    @Test
    void aJudgeWhoCallsTooOftenIsAskedToWaitWithoutAnyWrite() {
        assertTrue(f.engine.submit(eval("s-0", "team-a")).accepted());
        for (int i = 1; i < 30; i++) { // 29 more calls, each refused for its own reason
            assertEquals("this judge already evaluated this team in this round", f.engine.submit(eval("s-" + i, "team-a")).reason());
        }
        int size = f.journal.size();
        int published = f.published.size();
        Receipt busy = f.engine.submit(eval("s-30", "team-b"));
        assertFalse(busy.accepted());
        assertEquals(Receipt.BUSY, busy.reason());
        assertEquals(size, f.journal.size(), "nothing is written");
        assertEquals(published, f.published.size(), "nothing is published");
        assertTrue(f.engine.submit(eval("s-0", "team-a")).accepted(), "a resent evaluation still gets its receipt");
        f.clock.advanceSeconds(2);
        assertTrue(f.engine.submit(eval("s-30", "team-b")).accepted(), "one more call after 2 s");
    }

    @Test
    void forgedCallsInAJudgesNameNeverUseThatJudgesAllowance() {
        KeyPair stranger = Ed25519Keys.generate();
        for (int i = 0; i < 100; i++) {
            SignedScore forged = f.evaluation(stranger, "judge-1", "x-" + i, "team-a", EngineFixture.middleMarks(),
                    EngineFixture.goodWords());
            assertEquals("bad signature", f.engine.submit(forged).reason());
        }
        assertTrue(f.engine.submit(eval("s-1", "team-a")).accepted());
    }

    @Test
    void aReusedIdWithOtherContentIsRefused() {
        f.engine.submit(eval("s-1", "team-a"));
        assertEquals("score id already used with other content", f.engine.submit(eval("s-1", "team-b")).reason());
    }

    @Test
    void anEvaluationForAnotherRoundOrNonceIsRefused() {
        SignedScore wrongRound = ScorePayload.sign(judge1.getPrivate(), "s-1", "R0", "team-a", "judge-1",
                EngineFixture.middleMarks(), EngineFixture.goodWords(), f.engine.roundView().nonce());
        SignedScore wrongNonce = ScorePayload.sign(judge1.getPrivate(), "s-2", "R1", "team-a", "judge-1",
                EngineFixture.middleMarks(), EngineFixture.goodWords(), "old-nonce");
        assertEquals("wrong round", f.engine.submit(wrongRound).reason());
        assertEquals("wrong round nonce", f.engine.submit(wrongNonce).reason());
    }

    @Test
    void anUnknownTeamOrJudgeOrForeignKeyIsRefused() {
        assertEquals("unknown team", f.engine.submit(eval("s-1", "team-z")).reason());
        assertEquals("unknown judge", f.engine.submit(f.evaluation(judge1, "judge-9", "s-2", "team-a",
                EngineFixture.middleMarks(), EngineFixture.goodWords())).reason());
        assertEquals("bad signature", f.engine.submit(f.evaluation(Ed25519Keys.generate(), "judge-1", "s-3", "team-a",
                EngineFixture.middleMarks(), EngineFixture.goodWords())).reason());
    }

    @Test
    void aPeerNeverEvaluatesTheirOwnTeam() {
        KeyPair student = f.enroll("student-1", f.issueWithOwnTeam("student-1", "team-b"));
        assertEquals("conflict of interest: a judge never evaluates their own team", f.engine.submit(f.evaluation(student,
                "student-1", "s-1", "team-b", EngineFixture.middleMarks(), EngineFixture.goodWords())).reason());
        assertTrue(f.engine.submit(f.evaluation(student, "student-1", "s-2", "team-a", EngineFixture.middleMarks(),
                EngineFixture.goodWords())).accepted());
    }

    @Test
    void aJudgeEvaluatesEachTeamOnlyOncePerRound() {
        assertTrue(f.engine.submit(eval("s-1", "team-a")).accepted());
        assertEquals("this judge already evaluated this team in this round", f.engine.submit(eval("s-2", "team-a")).reason());
    }

    @Test
    void theGridRulesApplyOnTheServer() {
        SignedScore noComment = f.evaluation(judge1, "judge-1", "s-1", "team-a", Map.of("idea", 0, "code", 15),
                EngineFixture.goodWords());
        assertEquals("a comment is required for idea (a mark of 0, the full mark, or below half)",
                f.engine.submit(noComment).reason());
    }

    @Test
    void aMalformedEvaluationIsRefusedBeforeAnyLookup() {
        String nonce = f.engine.roundView().nonce();
        byte[] sig = eval("s-1", "team-a").signature();
        Map<String, Integer> marks = EngineFixture.middleMarks();
        Feedback words = EngineFixture.goodWords();
        String tooLong = "x".repeat(Scoring.MAX_FIELD_LENGTH + 1);
        Map<String, SignedScore> cases = new LinkedHashMap<>();
        cases.put("no score at all", null);
        cases.put("no id", new SignedScore(null, "R1", "team-a", "judge-1", marks, words, nonce, sig));
        cases.put("id with a separator", new SignedScore("s|1", "R1", "team-a", "judge-1", marks, words, nonce, sig));
        cases.put("id too long", new SignedScore(tooLong, "R1", "team-a", "judge-1", marks, words, nonce, sig));
        cases.put("round too long", new SignedScore("s-1", tooLong, "team-a", "judge-1", marks, words, nonce, sig));
        cases.put("no team", new SignedScore("s-1", "R1", null, "judge-1", marks, words, nonce, sig));
        cases.put("no judge", new SignedScore("s-1", "R1", "team-a", null, marks, words, nonce, sig));
        cases.put("no nonce", new SignedScore("s-1", "R1", "team-a", "judge-1", marks, words, null, sig));
        cases.put("short signature", new SignedScore("s-1", "R1", "team-a", "judge-1", marks, words, nonce, Arrays.copyOf(sig, 63)));
        cases.put("no marks", new SignedScore("s-1", "R1", "team-a", "judge-1", null, words, nonce, sig));
        cases.put("a mark with an odd id", new SignedScore("s-1", "R1", "team-a", "judge-1", Map.of("Idea!", 20), words, nonce, sig));
        cases.put("no words", new SignedScore("s-1", "R1", "team-a", "judge-1", marks, null, nonce, sig));
        cases.put("no final words", new SignedScore("s-1", "R1", "team-a", "judge-1", marks,
                new Feedback(Map.of(), null, "x", Map.of()), nonce, sig));
        int size = f.journal.size();
        cases.forEach((name, sent) -> {
            Receipt receipt = f.engine.submit(sent);
            assertEquals("malformed score", receipt.reason(), name);
            assertEquals("", receipt.scoreId(), name);
        });
        assertEquals(size, f.journal.size());
    }

    @Test
    void fieldsExactlyAtTheLengthLimitAreNotMalformed() {
        String atLimit = "x".repeat(Scoring.MAX_FIELD_LENGTH);
        assertTrue(f.engine.submit(eval(atLimit, "team-a")).accepted());
        assertEquals("unknown judge", f.engine.submit(f.evaluation(judge1, atLimit, "s-2", "team-b",
                EngineFixture.middleMarks(), EngineFixture.goodWords())).reason());
    }

    @Test
    void theRankingPutsTheBestAverageFirst() {
        f.engine.submit(f.evaluation(judge1, "judge-1", "s-1", "team-a", Map.of("idea", 15, "code", 10), EngineFixture.goodWords()));
        f.engine.submit(f.evaluation(judge1, "judge-1", "s-2", "team-b", Map.of("idea", 25, "code", 15), EngineFixture.goodWords()));
        assertEquals(List.of("team-b", "team-a", "team-c"), f.lastRanking().rows().stream().map(RankingEvent.Row::teamId).toList());
        KeyPair judge2 = f.judge("judge-2");
        f.engine.submit(f.evaluation(judge2, "judge-2", "s-3", "team-a", Map.of("idea", 25, "code", 15), EngineFixture.goodWords()));
        // team-a: (25 + 40) / 2 = 32.5, rounded to 33, plus the deadline point
        assertEquals(33 + 10, EngineFixture.row(f.lastRanking(), "team-a").averageTenths());
    }

    @Test
    void equalAveragesAreOrderedByTeamName() {
        assertTrue(f.command("close-round", Map.of("roundId", "R1")).ok());
        // listed b before a, so only the name order can put Team A first
        assertTrue(f.command("open-round", Map.of("roundId", "R2", "durationSeconds", 600, "teams", List.of("team-b", "team-a"))).ok());
        f.engine.submit(eval("s-1", "team-b"));
        f.engine.submit(eval("s-2", "team-a"));
        assertEquals(List.of("team-a", "team-b"), f.lastRanking().rows().stream().map(RankingEvent.Row::teamId).toList());
    }

    @Test
    void rankingEventsAreNumberedByRecordPosition() {
        f.engine.submit(eval("s-1", "team-a"));
        Journal.Entry last = f.journal.entries().get(f.journal.size() - 1);
        assertEquals(last.position() + 1, f.lastRanking().seq());
    }

    // ------------------------------------------------------------------ cases mutation testing found untested

    private int sent;

    private Receipt submit(Map<String, Integer> marks, Feedback words) {
        return f.engine.submit(f.evaluation(judge1, "judge-1", "s-" + ++sent, "team-a", marks, words));
    }

    @Test
    void anEvaluationMayCarry64MarksCommentsAndBoxesButNotOneMore() {
        Map<String, Integer> marks = new HashMap<>(EngineFixture.middleMarks());
        Map<String, String> comments = new HashMap<>();
        Map<String, String> boxes = new HashMap<>();
        for (int i = 0; marks.size() < Scoring.MAX_MARKS; i++) {
            marks.put("extra-" + i, 5);
        }
        for (int i = 0; i < Scoring.MAX_MARKS; i++) {
            comments.put("note-" + i, "A comment.");
            boxes.put("box-" + i, "A good reason.");
        }
        Feedback words = EngineFixture.goodWords();
        // at the limit the evaluation is read, and refused only for what it says
        assertTrue(submit(marks, words).reason().startsWith("unknown criterion extra-"));
        assertEquals("comment for an unknown criterion",
                submit(EngineFixture.middleMarks(), new Feedback(comments, words.works(), words.improve(), Map.of())).reason());
        assertTrue(submit(EngineFixture.middleMarks(), new Feedback(Map.of(), words.works(), words.improve(), boxes))
                .reason().startsWith("unknown bonus box box-"));
        marks.put("one-more", 5);
        comments.put("one-more", "A comment.");
        boxes.put("one-more", "A good reason.");
        assertEquals("malformed score", submit(marks, words).reason());
        assertEquals("malformed score",
                submit(EngineFixture.middleMarks(), new Feedback(comments, words.works(), words.improve(), Map.of())).reason());
        assertEquals("malformed score",
                submit(EngineFixture.middleMarks(), new Feedback(Map.of(), words.works(), words.improve(), boxes)).reason());
    }
}
