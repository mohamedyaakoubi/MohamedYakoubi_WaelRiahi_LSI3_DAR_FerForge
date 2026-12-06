package tn.fss.ferforge.common.dto;

import java.io.Serializable;

/**
 * The server's answer to a submitted score. When {@code accepted} is true, {@code position} and
 * {@code recordHash} name the record that holds the score, and {@code serverSignature} signs
 * {@code scoreId|position|recordHash} with the server key, so a judge can later prove the server
 * accepted it. When false, {@code reason} says why and the other fields are empty.
 */
public record Receipt(String scoreId, boolean accepted, String reason, long position, String recordHash,
                      long serverReceivedMillis, byte[] serverSignature) implements Serializable {

    /**
     * The reason given when a judge has used up their allowance of calls (threat model T76). It is
     * not a refusal of the evaluation: the app keeps it waiting and sends it again later.
     */
    public static final String BUSY = "busy: too many calls from this judge; send again in a moment";

    public static Receipt rejected(String scoreId, String reason) {
        return new Receipt(scoreId, false, reason, -1, "", 0, new byte[0]);
    }

    /** The bytes the server signs for an accepted score. */
    public static byte[] signedBytes(String scoreId, long position, String recordHash) {
        return (scoreId + "|" + position + "|" + recordHash).getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }
}
