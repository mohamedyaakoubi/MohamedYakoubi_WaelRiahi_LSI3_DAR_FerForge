package tn.fss.ferforge.gateway;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.json.CanonicalJson;

/**
 * Gives a team the comments written about it (ADR 0012, 0018; threat model T61 to T63; ASVS
 * v5.0.0-8.2.2). In peer review every student is a reviewer whose one-time code named their own
 * team, so the reviewer's key, enrolled in the browser, is also how the team proves who it is. The
 * browser signs a one-time challenge; the gateway checks the signature with the key in the record
 * and answers with the marks and comments about the reviewer's own team only, for closed rounds
 * only, without judge ids, score ids or times, ordered by fingerprint rather than by arrival.
 */
final class FeedbackAccess {

    /** The outcome: comments for a team, or the reason they are refused. */
    record Answer(boolean ok, String reason, String teamId, List<Map<String, Object>> evaluations,
                  List<Map<String, Object>> digests) {

        static Answer refused(String reason) {
            return new Answer(false, reason, "", List.of(), List.of());
        }
    }

    private FeedbackAccess() {}

    /** The bytes a reviewer's browser signs to read its team's comments. */
    static byte[] signedBytes(String judgeId, String challenge) {
        return CanonicalJson.bytes(Map.of("purpose", "read-feedback", "judgeId", judgeId, "challenge", challenge));
    }

    static Answer read(WebInput.FeedbackRequest request, RecordView.Snapshot record, Challenges challenges,
                       Predicate<String> roundClosed) {
        // the challenge goes first, so a captured request cannot be tried twice (T63)
        if (!challenges.use(request.challenge())) {
            return Answer.refused("unknown or expired challenge; ask for a new one");
        }
        RecordView.Reviewer reviewer = record.reviewers().get(request.judgeId());
        if (reviewer == null
                || !Ed25519Keys.verify(reviewer.publicKey(), signedBytes(request.judgeId(), request.challenge()), request.signature())) {
            return Answer.refused("the signature does not match an enrolled reviewer");
        }
        if (reviewer.ownTeam().isEmpty()) {
            return Answer.refused("this reviewer belongs to no team, so there are no comments to read");
        }
        List<RecordView.Score> mine = new ArrayList<>();
        for (RecordView.Score s : record.scores()) {
            if (s.teamId().equals(reviewer.ownTeam()) && roundClosed.test(s.roundId()) && record.words().containsKey(s.scoreId())) {
                mine.add(s);
            }
        }
        mine.sort(Comparator.comparing(RecordView.Score::feedbackHash));
        List<Map<String, Object>> evaluations = new ArrayList<>();
        for (RecordView.Score s : mine) {
            Feedback words = record.words().get(s.scoreId());
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("roundId", s.roundId());
            e.put("marks", new TreeMap<>(s.marks()));
            e.put("comments", new TreeMap<>(words.comments()));
            e.put("works", words.works());
            e.put("improve", words.improve());
            e.put("bonus", new TreeMap<>(words.bonus()));
            evaluations.add(e);
        }
        // the organizer's approved digests of the team, for closed rounds, in round order (design F14 b)
        List<Map<String, Object>> digests = new ArrayList<>();
        new java.util.TreeSet<>(record.scores().stream().map(RecordView.Score::roundId).toList()).forEach(roundId -> {
            List<String> sentences = record.digest(roundId, reviewer.ownTeam());
            if (!sentences.isEmpty() && roundClosed.test(roundId)) {
                digests.add(Map.of("roundId", roundId, "sentences", sentences));
            }
        });
        return new Answer(true, "", reviewer.ownTeam(), evaluations, digests);
    }
}
