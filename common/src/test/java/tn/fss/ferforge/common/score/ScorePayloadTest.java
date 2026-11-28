package tn.fss.ferforge.common.score;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.KeyPair;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.dto.SignedScore;

/** F4 and threat model T26, T27: what exactly a judge signs, and that every signed part is covered. */
class ScorePayloadTest {

    private static final Map<String, Integer> MARKS = Map.of("innovation", 75, "technical", 80);
    private static final Feedback WORDS = new Feedback(Map.of("innovation", "A new angle on judging."),
            "The live ranking works on every screen.", "Explain the audit tool in the video.",
            Map.of("more-technologies", "RMI, JNDI and JMS are all used."));
    private final KeyPair keys = Ed25519Keys.generate();
    private final String publicKey = Ed25519Keys.encodePublic(keys.getPublic());

    private SignedScore signed() {
        return ScorePayload.sign(keys.getPrivate(), "s-1", "R1", "team-A", "judge-1", MARKS, WORDS, "nonce-1");
    }

    @Test
    void theSignedBytesCoverIdsMarksBonusBoxesFingerprintAndNonce() {
        String bytes = new String(ScorePayload.signedBytes("s-1", "R1", "team-A", "judge-1", Map.of("b", 5, "a", 10),
                List.of("x"), "abc", "n-1"), UTF_8);
        assertEquals("{\"bonus\":[\"x\"],\"feedbackHash\":\"abc\",\"judgeId\":\"judge-1\",\"marks\":{\"a\":10,\"b\":5},"
                + "\"nonce\":\"n-1\",\"roundId\":\"R1\",\"scoreId\":\"s-1\",\"teamId\":\"team-A\"}", bytes);
    }

    @Test
    void anEvaluationSignedByItsJudgeVerifies() {
        assertTrue(ScorePayload.verify(signed(), publicKey));
    }

    @Test
    void changingAMarkBreaksTheSignature() {
        SignedScore s = signed();
        SignedScore forged = new SignedScore(s.scoreId(), s.roundId(), s.teamId(), s.judgeId(),
                Map.of("innovation", 100, "technical", 80), s.feedback(), s.nonce(), s.signature());
        assertFalse(ScorePayload.verify(forged, publicKey));
    }

    @Test
    void changingACommentBreaksTheSignature() {
        SignedScore s = signed();
        Feedback edited = new Feedback(Map.of("innovation", "Nothing new."), WORDS.works(), WORDS.improve(), WORDS.bonus());
        SignedScore forged = new SignedScore(s.scoreId(), s.roundId(), s.teamId(), s.judgeId(), s.marks(), edited,
                s.nonce(), s.signature());
        assertFalse(ScorePayload.verify(forged, publicKey));
    }

    @Test
    void tickingAnotherBonusBoxBreaksTheSignature() {
        SignedScore s = signed();
        Feedback moreBonus = new Feedback(WORDS.comments(), WORDS.works(), WORDS.improve(),
                Map.of("more-technologies", "RMI, JNDI and JMS are all used.", "advanced-features", "Docker image."));
        SignedScore forged = new SignedScore(s.scoreId(), s.roundId(), s.teamId(), s.judgeId(), s.marks(), moreBonus,
                s.nonce(), s.signature());
        assertFalse(ScorePayload.verify(forged, publicKey));
    }

    @Test
    void movingTheEvaluationToAnotherRoundBreaksTheSignature() {
        SignedScore s = signed();
        SignedScore replayed = new SignedScore(s.scoreId(), "R2", s.teamId(), s.judgeId(), s.marks(), s.feedback(),
                s.nonce(), s.signature());
        assertFalse(ScorePayload.verify(replayed, publicKey));
    }

    @Test
    void aMissingPartGivesFalseInsteadOfAnException() {
        SignedScore s = signed();
        assertFalse(ScorePayload.verify(new SignedScore(s.scoreId(), s.roundId(), s.teamId(), s.judgeId(), null,
                s.feedback(), s.nonce(), s.signature()), publicKey));
        assertFalse(ScorePayload.verify(new SignedScore(s.scoreId(), s.roundId(), s.teamId(), s.judgeId(), s.marks(),
                null, s.nonce(), s.signature()), publicKey));
    }

    @Test
    void theFingerprintOfTheWordsDoesNotDependOnTheOrderTheyWereTyped() {
        Map<String, String> oneOrder = new LinkedHashMap<>();
        oneOrder.put("a", "first");
        oneOrder.put("b", "second");
        Map<String, String> otherOrder = new LinkedHashMap<>();
        otherOrder.put("b", "second");
        otherOrder.put("a", "first");
        assertEquals(ScorePayload.feedbackHash(new Feedback(oneOrder, "w", "i", Map.of())),
                ScorePayload.feedbackHash(new Feedback(otherOrder, "w", "i", Map.of())));
    }

    // ------------------------------------------------------------------ cases mutation testing found untested

    @Test
    void theTickedBoxesAreKeptInTheClearAndSorted() {
        Feedback words = new Feedback(Map.of(), "Works.", "Improve.", Map.of("b-box", "Why b.", "a-box", "Why a."));
        assertEquals(List.of("a-box", "b-box"), ScorePayload.bonusIds(words));
        assertEquals(List.of(), ScorePayload.bonusIds(Feedback.none()));
    }
}
