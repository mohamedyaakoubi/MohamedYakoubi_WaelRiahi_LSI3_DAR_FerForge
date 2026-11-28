package tn.fss.ferforge.common.score;

import java.security.PrivateKey;
import java.util.List;
import java.util.Map;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.crypto.Fingerprints;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.common.json.CanonicalJson;

/**
 * What a judge signs for an evaluation (design F4): the canonical JSON of the ids, the marks, the
 * ticked bonus boxes, the SHA-256 fingerprint of the words, and the round nonce. Signing the
 * fingerprint instead of the words lets the record be audited without exposing the comments
 * (threat model T26), while a changed comment no longer matches its signed fingerprint (T27).
 */
public final class ScorePayload {

    private ScorePayload() {}

    public static String feedbackHash(Feedback feedback) {
        return Fingerprints.sha256Hex(CanonicalJson.bytes(Map.of("comments", feedback.comments(), "works", feedback.works(),
                "improve", feedback.improve(), "bonus", feedback.bonus())));
    }

    /** The ticked bonus boxes, sorted: they change the points, so they are signed in the clear. */
    public static List<String> bonusIds(Feedback feedback) {
        return feedback.bonus().keySet().stream().sorted().toList();
    }

    public static byte[] signedBytes(String scoreId, String roundId, String teamId, String judgeId,
                                     Map<String, Integer> marks, List<String> bonusIds, String feedbackHash, String nonce) {
        return CanonicalJson.bytes(Map.of("scoreId", scoreId, "roundId", roundId, "teamId", teamId, "judgeId", judgeId,
                "marks", marks, "bonus", bonusIds, "feedbackHash", feedbackHash, "nonce", nonce));
    }

    public static SignedScore sign(PrivateKey judgeKey, String scoreId, String roundId, String teamId, String judgeId,
                                   Map<String, Integer> marks, Feedback feedback, String nonce) {
        byte[] signature = Ed25519Keys.sign(judgeKey, signedBytes(scoreId, roundId, teamId, judgeId, marks,
                bonusIds(feedback), feedbackHash(feedback), nonce));
        return new SignedScore(scoreId, roundId, teamId, judgeId, marks, feedback, nonce, signature);
    }

    /** True only if the judge's key signed exactly these marks, bonus boxes and words. */
    public static boolean verify(SignedScore score, String judgePublicKeyBase64) {
        try {
            return Ed25519Keys.verify(judgePublicKeyBase64, signedBytes(score.scoreId(), score.roundId(), score.teamId(),
                    score.judgeId(), score.marks(), bonusIds(score.feedback()), feedbackHash(score.feedback()), score.nonce()),
                    score.signature());
        } catch (RuntimeException e) {
            return false; // a missing field cannot be signed data
        }
    }
}
