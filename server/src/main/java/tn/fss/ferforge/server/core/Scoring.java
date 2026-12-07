package tn.fss.ferforge.server.core;

import java.security.PrivateKey;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.dto.Receipt;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.common.grid.Grids;
import tn.fss.ferforge.common.score.ScorePayload;

/**
 * Accepts or refuses signed evaluations (design F3 to F5, F8, F10; threat model T2, T6, T13, T25,
 * T26, T29, T76). Checks in order: shape, a resent id, the round, the team, the judge, the signature,
 * the judge's allowance of calls, a conflict of interest, the round's plan (F9), one evaluation per
 * judge and team, the grid's rules. The words go to
 * the feedback store, the record keeps only their fingerprint. Not thread-safe on its own: the
 * engine's lock guards it.
 */
final class Scoring {

    static final int MAX_FIELD_LENGTH = 64;
    static final int MAX_MARKS = 64;
    private static final Pattern SCORE_ID = Pattern.compile("[A-Za-z0-9_-]{1," + MAX_FIELD_LENGTH + "}");
    private static final int SIGNATURE_BYTES = 64;

    private final RecordWriter record;
    private final FeedbackStore feedback;
    private final Clock clock;
    private final PrivateKey serverKey;
    private final EventState state;
    private final Enrollment enrollment;
    private final Ranking ranking;
    private final CallLimit calls;

    private final Map<String, Map<String, long[]>> totals = new HashMap<>(); // round -> team -> {sum, count}
    private final Set<String> evaluated = new HashSet<>(); // "round|judge|team"
    private final Map<String, Receipt> receiptsById = new HashMap<>();
    private final Map<String, SignedScore> scoresById = new HashMap<>();

    Scoring(RecordWriter record, FeedbackStore feedback, Clock clock, PrivateKey serverKey, EventState state,
            Enrollment enrollment, Ranking ranking) {
        this.record = record;
        this.feedback = feedback;
        this.clock = clock;
        this.serverKey = serverKey;
        this.state = state;
        this.enrollment = enrollment;
        this.ranking = ranking;
        this.calls = CallLimit.forScores(clock);
    }

    Receipt submit(SignedScore score) {
        if (malformed(score)) {
            // the id is not echoed back: it may be the oversized or odd text that was refused
            return Receipt.rejected("", "malformed score");
        }
        Receipt previous = receiptsById.get(score.scoreId());
        if (previous != null) {
            return sameContent(scoresById.get(score.scoreId()), score)
                    ? previous
                    : Receipt.rejected(score.scoreId(), "score id already used with other content");
        }
        Optional<String> refusal = check(score);
        if (refusal.isPresent()) {
            return Receipt.rejected(score.scoreId(), refusal.get());
        }
        long now = clock.wallMillis();
        feedback.append(score.scoreId(), score.feedback()); // the words first: a record never points to missing words
        Journal.Entry entry = record.append("score", publicPart(score));
        Receipt receipt = apply(score, entry, now);
        ranking.publish(entry.position(), totalsOf(score.roundId()));
        return receipt;
    }

    Map<String, long[]> totalsOf(String roundId) {
        return totals.getOrDefault(roundId, Map.of());
    }

    long evaluationsIn(String roundId) {
        return evaluated.stream().filter(key -> key.startsWith(roundId + "|")).count();
    }

    long evaluationsBy(String roundId, String judgeId) {
        return evaluated.stream().filter(key -> key.startsWith(roundId + "|" + judgeId + "|")).count();
    }

    /** Fields missing, oversized or of the wrong shape are refused before any lookup (threat model T13, T28). */
    private static boolean malformed(SignedScore s) {
        if (s == null || s.scoreId() == null || !SCORE_ID.matcher(s.scoreId()).matches()
                || tooLong(s.roundId()) || tooLong(s.teamId()) || tooLong(s.judgeId()) || tooLong(s.nonce())
                || s.signature() == null || s.signature().length != SIGNATURE_BYTES
                || s.marks() == null || s.marks().size() > MAX_MARKS || s.feedback() == null) {
            return true;
        }
        Feedback f = s.feedback();
        return f.comments() == null || f.comments().size() > MAX_MARKS || f.works() == null || f.improve() == null
                || f.bonus() == null || f.bonus().size() > MAX_MARKS
                || s.marks().keySet().stream().anyMatch(k -> !Grids.ID.matcher(k).matches());
    }

    private static boolean tooLong(String text) {
        return text == null || text.length() > MAX_FIELD_LENGTH;
    }

    private Optional<String> check(SignedScore score) {
        Round round = state.round();
        if (state.event() == null || round == null) {
            return Optional.of("no round open");
        }
        if (!round.isOpen(clock)) {
            return Optional.of("round closed");
        }
        if (!round.id().equals(score.roundId())) {
            return Optional.of("wrong round");
        }
        if (!round.nonce().equals(score.nonce())) {
            return Optional.of("wrong round nonce");
        }
        if (!round.teams().contains(score.teamId())) {
            return Optional.of("unknown team");
        }
        Optional<Enrollment.Judge> judge = enrollment.judge(score.judgeId());
        if (judge.isEmpty()) {
            return Optional.of("unknown judge");
        }
        if (!ScorePayload.verify(score, judge.get().publicKey())) {
            return Optional.of("bad signature");
        }
        if (!calls.tryCall(score.judgeId())) {
            return Optional.of(Receipt.BUSY);
        }
        if (score.teamId().equals(judge.get().ownTeam())) {
            return Optional.of("conflict of interest: a judge never evaluates their own team");
        }
        if (!state.assigned(score.judgeId(), score.teamId())) {
            return Optional.of("this team is not assigned to this judge in this round"); // T59
        }
        if (evaluated.contains(round.id() + "|" + score.judgeId() + "|" + score.teamId())) {
            return Optional.of("this judge already evaluated this team in this round");
        }
        return EvaluationRules.check(state.event().grid(), score);
    }

    private static Map<String, Object> publicPart(SignedScore s) {
        return Map.of("scoreId", s.scoreId(), "roundId", s.roundId(), "teamId", s.teamId(), "judgeId", s.judgeId(),
                "marks", s.marks(), "bonus", ScorePayload.bonusIds(s.feedback()),
                "feedbackHash", ScorePayload.feedbackHash(s.feedback()), "nonce", s.nonce(),
                "signature", Base64.getEncoder().encodeToString(s.signature()));
    }

    private Receipt apply(SignedScore score, Journal.Entry entry, long serverMillis) {
        long[] team = totals.computeIfAbsent(score.roundId(), r -> new LinkedHashMap<>())
                .computeIfAbsent(score.teamId(), t -> new long[2]);
        team[0] += score.marksTotalTenths() + state.event().grid().bonusTenths(score.feedback().bonus().size());
        team[1] += 1;
        evaluated.add(score.roundId() + "|" + score.judgeId() + "|" + score.teamId());
        byte[] signature = Ed25519Keys.sign(serverKey, Receipt.signedBytes(score.scoreId(), entry.position(), entry.hash()));
        Receipt receipt = new Receipt(score.scoreId(), true, "", entry.position(), entry.hash(), serverMillis, signature);
        receiptsById.put(score.scoreId(), receipt);
        scoresById.put(score.scoreId(), score);
        return receipt;
    }

    private static boolean sameContent(SignedScore a, SignedScore b) {
        return a.roundId().equals(b.roundId()) && a.teamId().equals(b.teamId()) && a.judgeId().equals(b.judgeId())
                && a.marks().equals(b.marks()) && a.nonce().equals(b.nonce())
                && ScorePayload.feedbackHash(a.feedback()).equals(ScorePayload.feedbackHash(b.feedback()))
                && Arrays.equals(a.signature(), b.signature());
    }

    /** Every accepted evaluation of the rounds kept, in record order (for the organizer's reviews view). */
    java.util.List<SignedScore> accepted(java.util.function.Predicate<String> round) {
        return scoresById.values().stream().filter(s -> round.test(s.roundId()))
                .sorted(java.util.Comparator.comparingLong(s -> receiptsById.get(s.scoreId()).position())).toList();
    }

    /** Rebuilds one accepted evaluation from the record and its words; a missing or changed text stops the start (T27). */
    @SuppressWarnings("unchecked")
    void replay(Map<String, Object> p, Journal.Entry e) {
        String scoreId = (String) p.get("scoreId");
        Feedback words = feedback.get(scoreId).orElseThrow(
                () -> new IllegalStateException("the words of score " + scoreId + " are missing"));
        if (!ScorePayload.feedbackHash(words).equals(p.get("feedbackHash"))) {
            throw new IllegalStateException("the words of score " + scoreId + " do not match the record");
        }
        Map<String, Integer> marks = new HashMap<>();
        ((Map<String, Object>) p.get("marks")).forEach((k, v) -> marks.put(k, ((Number) v).intValue()));
        SignedScore score = new SignedScore(scoreId, (String) p.get("roundId"), (String) p.get("teamId"),
                (String) p.get("judgeId"), marks, words, (String) p.get("nonce"),
                Base64.getDecoder().decode((String) p.get("signature")));
        apply(score, e, e.serverMillis());
    }
}
