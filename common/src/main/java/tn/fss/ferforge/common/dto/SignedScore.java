package tn.fss.ferforge.common.dto;

import java.io.Serializable;

/**
 * A score as the judge signed it (design F4). The mark is in tenths of a point, so 7.5 is 75.
 * The signature covers every other field (see {@code ScorePayload}).
 */
public record SignedScore(String scoreId, String roundId, String teamId, String judgeId, int tenths,
                          String nonce, byte[] signature) implements Serializable {}
