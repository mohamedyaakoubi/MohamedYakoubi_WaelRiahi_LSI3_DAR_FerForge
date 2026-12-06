package tn.fss.ferforge.gateway;

import java.security.KeyPair;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.common.json.CanonicalJson;
import tn.fss.ferforge.common.record.RecordChain;
import tn.fss.ferforge.common.score.ScorePayload;

/** Builds a record and its comments file line by line, with real keys, signatures and fingerprints. */
final class RecordFixture {

    final List<String> record = new ArrayList<>();
    final List<String> comments = new ArrayList<>();
    final List<String> digests = new ArrayList<>();
    final Map<String, KeyPair> keys = new HashMap<>();
    private String head = RecordChain.GENESIS;

    void add(String type, Map<String, Object> payload) {
        RecordChain.Link link = RecordChain.link(record.size(), type, payload, 1_000L + record.size(), head);
        head = link.hash();
        record.add(RecordChain.line(link));
    }

    void reviewer(String judgeId, String ownTeam) {
        keys.put(judgeId, Ed25519Keys.generate());
        add("code-issued", Map.of("judgeId", judgeId, "ownTeam", ownTeam, "codeHash", "hash-" + judgeId, "expiresAtMillis", 5L));
        add("judge-enrolled", Map.of("judgeId", judgeId, "publicKey", publicKey(judgeId), "codeHash", "hash-" + judgeId));
    }

    String publicKey(String judgeId) {
        return Ed25519Keys.encodePublic(keys.get(judgeId).getPublic());
    }

    /** Adds one signed evaluation and its words; returns the fingerprint of the words. */
    String score(String scoreId, String judgeId, String roundId, String teamId, String works) {
        Feedback words = new Feedback(Map.of("subject", "a comment on the subject"), works, "improve the video a little", Map.of());
        SignedScore s = ScorePayload.sign(keys.get(judgeId).getPrivate(), scoreId, roundId, teamId, judgeId, Map.of("subject", 25),
                words, "nonce");
        String hash = ScorePayload.feedbackHash(words);
        comments.add(CanonicalJson.write(Map.of("scoreId", scoreId, "hash", hash, "comments", words.comments(),
                "works", words.works(), "improve", words.improve(), "bonus", words.bonus())));
        add("score", Map.of("scoreId", scoreId, "roundId", roundId, "teamId", teamId, "judgeId", judgeId, "marks", s.marks(),
                "bonus", List.of(), "feedbackHash", hash, "nonce", "nonce",
                "signature", Base64.getEncoder().encodeToString(s.signature())));
        return hash;
    }

    RecordView.Snapshot snapshot() {
        return RecordView.build(record, comments, digests);
    }

    /** Writes a digest's line as the server does, and its approval record if {@code approved}. */
    String digest(String roundId, String teamId, boolean approved, String... texts) {
        List<Map<String, String>> sentences = new ArrayList<>();
        for (int i = 0; i < texts.length; i++) {
            sentences.add(Map.of("text", texts[i], "source", "c" + (i + 1)));
        }
        String hash = tn.fss.ferforge.common.score.DigestPayload.fingerprint(roundId, teamId, sentences);
        digests.add(CanonicalJson.write(Map.of("roundId", roundId, "teamId", teamId, "hash", hash, "sentences", sentences)));
        if (approved) {
            add("digest-approved", Map.of("seq", 50L, "roundId", roundId, "teamId", teamId, "digestHash", hash, "sentences", texts.length));
        }
        return hash;
    }

    static String text(List<String> lines) {
        return String.join("\n", lines) + "\n";
    }
}
