package tn.fss.ferforge.common.dto;

import java.io.Serializable;
import java.util.Map;

/**
 * An evaluation as the judge signed it (design F3, F4): a mark in tenths of a point for each
 * criterion of the round's grid (7.5 is 75), and the words of the evaluation. The signature covers
 * the marks, the ticked bonus boxes and the fingerprint of the words (see {@code ScorePayload}).
 */
public record SignedScore(String scoreId, String roundId, String teamId, String judgeId, Map<String, Integer> marks,
                          Feedback feedback, String nonce, byte[] signature) implements Serializable {

    public SignedScore {
        marks = marks == null ? null : Map.copyOf(marks);
    }

    /** The sum of the marks, in tenths. */
    public int marksTotalTenths() {
        return marks.values().stream().mapToInt(Integer::intValue).sum();
    }
}
