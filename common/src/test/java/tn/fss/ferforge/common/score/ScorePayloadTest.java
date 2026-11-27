package tn.fss.ferforge.common.score;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.dto.SignedScore;

/** F4: what exactly a judge signs, and that every signed field is covered. */
class ScorePayloadTest {

    @Test
    void theSignedBytesCoverEveryField() {
        String bytes = new String(ScorePayload.signedBytes("s-1", "R1", "team-A", "judge-1", 75, "nonce-1"));
        assertEquals("{\"judgeId\":\"judge-1\",\"nonce\":\"nonce-1\",\"roundId\":\"R1\","
                + "\"scoreId\":\"s-1\",\"teamId\":\"team-A\",\"tenths\":75}", bytes);
    }

    @Test
    void aScoreSignedByItsJudgeVerifies() {
        var keys = Ed25519Keys.generate();
        SignedScore score = ScorePayload.sign(keys.getPrivate(), "s-1", "R1", "team-A", "judge-1", 75, "nonce-1");
        assertTrue(ScorePayload.verify(score, Ed25519Keys.encodePublic(keys.getPublic())));
    }

    @Test
    void changingTheMarkAfterSigningBreaksTheSignature() {
        var keys = Ed25519Keys.generate();
        SignedScore score = ScorePayload.sign(keys.getPrivate(), "s-1", "R1", "team-A", "judge-1", 75, "nonce-1");
        SignedScore forged = new SignedScore(score.scoreId(), score.roundId(), score.teamId(), score.judgeId(),
                95, score.nonce(), score.signature());
        assertFalse(ScorePayload.verify(forged, Ed25519Keys.encodePublic(keys.getPublic())));
    }

    @Test
    void movingTheScoreToAnotherRoundBreaksTheSignature() {
        var keys = Ed25519Keys.generate();
        SignedScore score = ScorePayload.sign(keys.getPrivate(), "s-1", "R1", "team-A", "judge-1", 75, "nonce-1");
        SignedScore replayed = new SignedScore(score.scoreId(), "R2", score.teamId(), score.judgeId(),
                score.tenths(), score.nonce(), score.signature());
        assertFalse(ScorePayload.verify(replayed, Ed25519Keys.encodePublic(keys.getPublic())));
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
}
