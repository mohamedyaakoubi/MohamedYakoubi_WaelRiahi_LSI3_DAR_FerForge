package tn.fss.ferforge.server.core;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;

/**
 * A scoring round (design F1). Its deadline is "duration elapsed since opening" on the monotonic
 * clock, so changing the system date never opens or closes it (ADR 0006, threat model T7, T8).
 * The organizer can extend or close it. Not thread-safe on its own: the engine's lock guards it.
 */
public final class Round {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final String id;
    private final List<String> teams;
    private final long openedAtNanos;
    private final String nonce;
    private long durationNanos;
    private boolean closed;

    private Round(String id, List<String> teams, long openedAtNanos, long durationNanos, String nonce) {
        this.id = id;
        this.teams = List.copyOf(teams);
        this.openedAtNanos = openedAtNanos;
        this.durationNanos = durationNanos;
        this.nonce = nonce;
    }

    public static String newNonce() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    public static Round open(String id, List<String> teams, long durationSeconds, Clock clock) {
        return open(id, teams, durationSeconds, newNonce(), clock);
    }

    public static Round open(String id, List<String> teams, long durationSeconds, String nonce, Clock clock) {
        return new Round(id, teams, clock.monotonicNanos(), durationSeconds * 1_000_000_000L, nonce);
    }

    /**
     * A round that was open when the server stopped: it runs for what the record says is left of it,
     * with the same nonce, so judges' apps keep working (threat model T30).
     */
    public static Round resume(String id, List<String> teams, long remainingMillis, String nonce, Clock clock) {
        return new Round(id, teams, clock.monotonicNanos(), Math.max(0, remainingMillis) * 1_000_000L, nonce);
    }

    public void extend(long extraSeconds) {
        durationNanos += extraSeconds * 1_000_000_000L;
    }

    public void close() {
        closed = true;
    }

    public boolean isOpen(Clock clock) {
        return !closed && clock.monotonicNanos() - openedAtNanos < durationNanos;
    }

    public long remainingMillis(Clock clock) {
        if (closed) {
            return 0;
        }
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
