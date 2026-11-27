package tn.fss.ferforge.common.score;

import java.security.PrivateKey;
import java.util.Map;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.crypto.Fingerprints;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.common.json.CanonicalJson;

/** What a judge signs for a score (design F4): the canonical JSON of every field but the signature. */
public final class ScorePayload {

    private ScorePayload() {}

    public static String feedbackHash(Feedback feedback) {
        return Fingerprints.sha256Hex(CanonicalJson.bytes(Map.of("comments", feedback.comments(), "works", feedback.works(),
                "improve", feedback.improve(), "bonus", feedback.bonus())));
    }

    public static byte[] signedBytes(String scoreId, String roundId, String teamId, String judgeId, int tenths,
                                     String nonce) {
        return CanonicalJson.bytes(Map.of(
                "scoreId", scoreId, "roundId", roundId, "teamId", teamId,
                "judgeId", judgeId, "tenths", tenths, "nonce", nonce));
    }

    public static SignedScore sign(PrivateKey judgeKey, String scoreId, String roundId, String teamId, String judgeId,
                                   int tenths, String nonce) {
        byte[] signature = Ed25519Keys.sign(judgeKey, signedBytes(scoreId, roundId, teamId, judgeId, tenths, nonce));
        return new SignedScore(scoreId, roundId, teamId, judgeId, tenths, nonce, signature);
    }

    public static boolean verify(SignedScore score, String judgePublicKeyBase64) {
        return Ed25519Keys.verify(judgePublicKeyBase64,
                signedBytes(score.scoreId(), score.roundId(), score.teamId(), score.judgeId(), score.tenths(),
                        score.nonce()),
                score.signature());
    }
}
