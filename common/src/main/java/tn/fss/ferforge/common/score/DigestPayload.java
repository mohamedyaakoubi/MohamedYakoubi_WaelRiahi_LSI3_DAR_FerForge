package tn.fss.ferforge.common.score;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tn.fss.ferforge.common.crypto.Fingerprints;
import tn.fss.ferforge.common.json.CanonicalJson;

/**
 * The fingerprint of a team's feedback digest (design F14 b; threat model T74): it covers the round,
 * the team and the sentences with the comment each cites. The organizer approves a digest by this
 * fingerprint, the record keeps it, and whoever shows the digest checks the text against it.
 */
public final class DigestPayload {

    private DigestPayload() {}

    public static String fingerprint(String roundId, String teamId, List<Map<String, String>> sentences) {
        Map<String, Object> covered = new LinkedHashMap<>();
        covered.put("roundId", roundId);
        covered.put("teamId", teamId);
        covered.put("sentences", sentences);
        return Fingerprints.sha256Hex(CanonicalJson.write(covered).getBytes(StandardCharsets.UTF_8));
    }
}
