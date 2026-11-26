package tn.fss.ferforge.server.core;

import java.security.PrivateKey;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.Receipt;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.common.score.ScorePayload;
import tn.fss.ferforge.messaging.RankingEvent;

/**
 * Accepts or refuses signed scores (design F4, F5, F10). {@link #submit} is synchronized: checking
 * "is the round still open?" and recording the score happen as one step, so no score is accepted
 * after the close and none is counted twice, whatever the number of judges sending at once.
 */
public final class Scoring {

    /** Highest mark, in tenths: 10 points. The grading grid replaces this in slice S2. */
    public static final int MAX_TENTHS = 100;

    /** Longest id, name or nonce accepted in a score; anything longer is refused before any lookup. */
    public static final int MAX_FIELD_LENGTH = 64;

    /** Score ids are short and plain (the judge app sends a UUID), so they cannot bloat the record. */
    private static final Pattern SCORE_ID = Pattern.compile("[A-Za-z0-9_-]{1," + MAX_FIELD_LENGTH + "}");

    /** An Ed25519 signature is always 64 bytes. */
    private static final int SIGNATURE_BYTES = 64;

    private final Round round;
    private final JudgeRegistry judges;
    private final Journal journal;
    private final Clock clock;
    private final PrivateKey serverKey;
    private final Consumer<RankingEvent> publisher;

    private final Map<String, Receipt> receiptsById = new HashMap<>();
    private final Map<String, SignedScore> scoresById = new HashMap<>();
    private final Map<String, long[]> totals = new LinkedHashMap<>(); // teamId -> {totalTenths, count}
    private long seq;

    public Scoring(Round round, JudgeRegistry judges, Journal journal, Clock clock, PrivateKey serverKey,
                   Consumer<RankingEvent> publisher) {
        this.round = round;
        this.judges = judges;
        this.journal = journal;
        this.clock = clock;
        this.serverKey = serverKey;
        this.publisher = publisher;
        for (String team : round.teams()) {
            totals.put(team, new long[2]);
        }
    }

    public synchronized Receipt submit(SignedScore score) {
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
        Journal.Entry entry = journal.append("score", payloadOf(score), now);
        long[] team = totals.get(score.teamId());
        team[0] += score.tenths();
        team[1] += 1;
        seq++;
        byte[] signature = Ed25519Keys.sign(serverKey, Receipt.signedBytes(score.scoreId(), entry.position(), entry.hash()));
        Receipt receipt = new Receipt(score.scoreId(), true, "", entry.position(), entry.hash(), now, signature);
        receiptsById.put(score.scoreId(), receipt);
        scoresById.put(score.scoreId(), score);
        publish(new RankingEvent(seq, round.id(), rankingRows()));
        return receipt;
    }

    /**
     * A score arrives from the network: a field may be missing (RMI delivers nulls), oversized or of
     * the wrong shape. Such a score is refused before it reaches any lookup or the record (T13).
     */
    private static boolean malformed(SignedScore s) {
        return s == null || s.scoreId() == null || !SCORE_ID.matcher(s.scoreId()).matches()
                || tooLong(s.roundId()) || tooLong(s.teamId()) || tooLong(s.judgeId()) || tooLong(s.nonce())
                || s.signature() == null || s.signature().length != SIGNATURE_BYTES;
    }

    private static boolean tooLong(String text) {
        return text == null || text.length() > MAX_FIELD_LENGTH;
    }

    private Optional<String> check(SignedScore score) {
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
        if (score.tenths() < 0 || score.tenths() > MAX_TENTHS) {
            return Optional.of("mark out of range");
        }
        Optional<String> key = judges.publicKeyOf(score.judgeId());
        if (key.isEmpty()) {
            return Optional.of("unknown judge");
        }
        if (!ScorePayload.verify(score, key.get())) {
            return Optional.of("bad signature");
        }
        return Optional.empty();
    }

    private void publish(RankingEvent event) {
        try {
            publisher.accept(event);
        } catch (RuntimeException e) {
            // the score is already recorded; the next event carries the full ranking again
        }
    }

    private List<RankingEvent.Row> rankingRows() {
        List<RankingEvent.Row> rows = new ArrayList<>();
        totals.forEach((team, t) -> rows.add(new RankingEvent.Row(team, t[0], (int) t[1])));
        rows.sort(Comparator.comparingLong(RankingEvent.Row::averageTenths).reversed()
                .thenComparing(RankingEvent.Row::teamId));
        return rows;
    }

    private static boolean sameContent(SignedScore a, SignedScore b) {
        return a.roundId().equals(b.roundId()) && a.teamId().equals(b.teamId()) && a.judgeId().equals(b.judgeId())
                && a.tenths() == b.tenths() && a.nonce().equals(b.nonce())
                && java.util.Arrays.equals(a.signature(), b.signature());
    }

    private static Map<String, Object> payloadOf(SignedScore s) {
        return Map.of("scoreId", s.scoreId(), "roundId", s.roundId(), "teamId", s.teamId(), "judgeId", s.judgeId(),
                "tenths", s.tenths(), "nonce", s.nonce(), "signature", Base64.getEncoder().encodeToString(s.signature()));
    }
}
