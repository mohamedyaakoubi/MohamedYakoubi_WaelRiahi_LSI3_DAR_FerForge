package tn.fss.ferforge.common.dto;

import java.io.Serializable;
import java.util.List;

/**
 * What a judge app needs to know about the current round. {@code remainingMillis} is measured by
 * the server (design section 5); the app counts down from it with its own monotonic clock.
 */
public record RoundView(String roundId, List<String> teams, boolean open, long remainingMillis, String nonce,
                        String serverPublicKey) implements Serializable {}
