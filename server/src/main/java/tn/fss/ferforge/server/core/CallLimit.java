package tn.fss.ferforge.server.core;

import java.util.HashMap;
import java.util.Map;

/**
 * Each judge's allowance of remote calls (threat model T76; ASVS v5.0.0-2.4.1, 15.2.2). A judge may
 * make {@code burst} calls at once; after that, one call comes back each {@code refillNanos} of the
 * server's monotonic clock, up to the burst again. Callers count a call only after the judge's
 * signature has been checked, so the table holds enrolled judges only and a forged call never uses
 * another judge's allowance. The table lives in memory: a restart gives every judge a full allowance.
 */
public final class CallLimit {

    private static final long SECOND = 1_000_000_000L;

    private final int burst;
    private final long refillNanos;
    private final Clock clock;
    private final Map<String, long[]> allowances = new HashMap<>(); // judge -> {calls left, time of the last refill}

    public CallLimit(int burst, long refillNanos, Clock clock) {
        if (burst <= 0 || refillNanos <= 0) {
            throw new IllegalArgumentException("a call limit needs a burst and a refill period above zero");
        }
        this.burst = burst;
        this.refillNanos = refillNanos;
        this.clock = clock;
    }

    /** The score service: 30 calls at once (above any peer review's number of teams), then one every 2 s. */
    public static CallLimit forScores(Clock clock) {
        return new CallLimit(30, 2 * SECOND, clock);
    }

    /** The AI service: 20 calls at once, then one every half second (the judge app asks once a second). */
    public static CallLimit forChecks(Clock clock) {
        return new CallLimit(20, SECOND / 2, clock);
    }

    /** True, and one call counted, when the judge still has a call left; false otherwise. */
    public synchronized boolean tryCall(String judgeId) {
        long now = clock.monotonicNanos();
        long[] a = allowances.computeIfAbsent(judgeId, k -> new long[] {burst, now});
        long periods = (now - a[1]) / refillNanos;
        if (periods > 0) {
            a[0] = Math.min(burst, a[0] + periods);
            a[1] = a[0] == burst ? now : a[1] + periods * refillNanos;
        }
        if (a[0] == 0) {
            return false;
        }
        a[0]--;
        return true;
    }
}
