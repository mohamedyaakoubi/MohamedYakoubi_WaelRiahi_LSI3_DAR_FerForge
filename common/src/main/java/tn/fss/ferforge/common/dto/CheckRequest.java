package tn.fss.ferforge.common.dto;

import java.io.Serializable;

/**
 * A judge asks whether a comment fits its mark (design F14 a), before sending anything. Signed with
 * the judge's key (see {@code CheckPayload}), because each request may cost money counted for that
 * judge (threat model T70). Nothing of it is written to the record.
 */
public record CheckRequest(String judgeId, String requestId, String criterionId, int markTenths, String comment, String nonce,
                           byte[] signature) implements Serializable {}
