package tn.fss.ferforge.common.score;

import java.security.PrivateKey;
import java.util.Map;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.crypto.Fingerprints;
import tn.fss.ferforge.common.dto.CheckRequest;
import tn.fss.ferforge.common.json.CanonicalJson;

/** What a judge signs when asking for a comment check; the type keeps it from passing for anything else signed. */
public final class CheckPayload {

    private CheckPayload() {}

    private static byte[] signedBytes(String judgeId, String requestId, String criterionId, int markTenths, String comment, String nonce) {
        return CanonicalJson.bytes(Map.of("type", "comment-check", "judgeId", judgeId, "requestId", requestId,
                "criterionId", criterionId, "markTenths", markTenths, "comment", comment, "nonce", nonce));
    }

    public static CheckRequest sign(PrivateKey judgeKey, String judgeId, String requestId, String criterionId, int markTenths,
                                    String comment, String nonce) {
        return new CheckRequest(judgeId, requestId, criterionId, markTenths, comment, nonce,
                Ed25519Keys.sign(judgeKey, signedBytes(judgeId, requestId, criterionId, markTenths, comment, nonce)));
    }

    public static boolean verify(CheckRequest r, String judgePublicKeyBase64) {
        try {
            return Ed25519Keys.verify(judgePublicKeyBase64,
                    signedBytes(r.judgeId(), r.requestId(), r.criterionId(), r.markTenths(), r.comment(), r.nonce()), r.signature());
        } catch (RuntimeException e) {
            return false; // a missing field cannot be signed data
        }
    }

    /** Names the request by its whole content, so a repeat is recognised and a changed one is not. */
    public static String fingerprint(CheckRequest r) {
        return Fingerprints.sha256Hex(signedBytes(r.judgeId(), r.requestId(), r.criterionId(), r.markTenths(), r.comment(), r.nonce()));
    }
}
