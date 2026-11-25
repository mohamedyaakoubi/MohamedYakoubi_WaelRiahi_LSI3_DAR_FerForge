package tn.fss.ferforge.common.score;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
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
}
