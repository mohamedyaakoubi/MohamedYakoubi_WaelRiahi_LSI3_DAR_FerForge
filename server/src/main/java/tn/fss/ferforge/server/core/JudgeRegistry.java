package tn.fss.ferforge.server.core;

import java.security.GeneralSecurityException;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.EnrollResult;

/**
 * Enrollment (design F2, threat model T3): each one-time code belongs to one judge id and binds the
 * first valid public key presented with it. The server keeps only public keys.
 */
public final class JudgeRegistry {

    private final Map<String, String> unusedCodes;
    private final Map<String, String> publicKeys = new HashMap<>();

    public JudgeRegistry(Map<String, String> codeToJudgeId) {
        this.unusedCodes = new HashMap<>(codeToJudgeId);
    }

    public synchronized EnrollResult enroll(String code, String publicKeyBase64, String displayName) {
        String judgeId = unusedCodes.get(code); // a HashMap: a null code simply finds nothing
        if (judgeId == null) {
            return new EnrollResult(false, "", "unknown or used code");
        }
        if (publicKeyBase64 == null) {
            return new EnrollResult(false, "", "invalid public key");
        }
        try {
            Ed25519Keys.decodePublic(publicKeyBase64);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            return new EnrollResult(false, "", "invalid public key");
        }
        unusedCodes.remove(code);
        publicKeys.put(judgeId, publicKeyBase64);
        return new EnrollResult(true, judgeId, "");
    }

    public synchronized Optional<String> publicKeyOf(String judgeId) {
        return Optional.ofNullable(publicKeys.get(judgeId));
    }
}
