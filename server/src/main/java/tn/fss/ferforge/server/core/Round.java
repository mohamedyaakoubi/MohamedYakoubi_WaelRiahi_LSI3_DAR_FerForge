package tn.fss.ferforge.server.core;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;

/**
 * A scoring round (design F1). Its deadline is "duration elapsed since opening" on the monotonic
 * clock, so changing the system date never opens or closes it (ADR 0006, threat model T7, T8).
 */
public final class Round {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final String id;
    private final List<String> teams;
    private final long openedAtNanos;
    private final long durationNanos;
    private final String nonce;

    private Round(String id, List<String> teams, long openedAtNanos, long durationNanos, String nonce) {
        this.id = id;
        this.teams = List.copyOf(teams);
        this.openedAtNanos = openedAtNanos;
        this.durationNanos = durationNanos;
        this.nonce = nonce;
    }

    public static Round open(String id, List<String> teams, long durationSeconds, Clock clock) {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return new Round(id, teams, clock.monotonicNanos(), durationSeconds * 1_000_000_000L, HexFormat.of().formatHex(bytes));
    }

    public boolean isOpen(Clock clock) {
        return clock.monotonicNanos() - openedAtNanos < durationNanos;
    }

    public long remainingMillis(Clock clock) {
        long left = durationNanos - (clock.monotonicNanos() - openedAtNanos);
        return Math.max(0, left / 1_000_000L);
    }

    public String id() {
        return id;
    }

    public List<String> teams() {
        return teams;
    }

    public String nonce() {
        return nonce;
    }
}
