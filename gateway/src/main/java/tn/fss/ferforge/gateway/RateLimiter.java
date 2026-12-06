package tn.fss.ferforge.gateway;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * At most {@code max} events per key in a sliding window (threat model T64, T65, T69; ASVS
 * v5.0.0-2.4.1), timed on a monotonic clock. The table holds at most {@code maxKeys} keys; when it is
 * full, keys with nothing in the window go first, so a flood of new addresses never lifts a live
 * limit (the lesson of T23); when every key is live, a new key is refused. Thread-safe.
 */
final class RateLimiter {

    private final int max;
    private final long windowNanos;
    private final int maxKeys;
    private final LongSupplier nanos;
    private final Map<String, Deque<Long>> events = new HashMap<>();

    RateLimiter(int max, long windowNanos, int maxKeys, LongSupplier nanos) {
        if (max < 1 || windowNanos < 1 || maxKeys < 1) {
            throw new IllegalArgumentException("limits must be positive");
        }
        this.max = max;
        this.windowNanos = windowNanos;
        this.maxKeys = maxKeys;
        this.nanos = nanos;
    }

    /** Counts one event for {@code key} if it is under the limit; false (and nothing counted) if not. */
    synchronized boolean tryAcquire(String key) {
        return !full(key) && add(key);
    }

    /** True if {@code key} already reached the limit in the window. Counts nothing. */
    synchronized boolean full(String key) {
        return count(key) >= max;
    }

    /** How many events {@code key} has in the window now. */
    synchronized int count(String key) {
        Deque<Long> recent = events.get(key);
        if (recent == null) {
            return 0;
        }
        expire(recent, nanos.getAsLong());
        return recent.size();
    }

    /**
     * Counts one event for {@code key}, whatever the limit (for failures counted after the fact).
     * Returns false when the table is full of live keys and {@code key} is new: it is then not
     * tracked, and {@link #tryAcquire} refuses it (fail closed during a flood of addresses).
     */
    synchronized boolean add(String key) {
        long now = nanos.getAsLong();
        if (events.size() >= maxKeys && !events.containsKey(key)) {
            events.values().removeIf(times -> {
                expire(times, now);
                return times.isEmpty();
            });
            if (events.size() >= maxKeys) {
                return false; // every key is live: existing limits stay, the newcomer waits
            }
        }
        events.computeIfAbsent(key, k -> new ArrayDeque<>()).addLast(now);
        return true;
    }

    /** How many keys the table holds (for tests). */
    synchronized int keys() {
        return events.size();
    }

    private void expire(Deque<Long> times, long now) {
        while (!times.isEmpty() && now - times.peekFirst() >= windowNanos) {
            times.pollFirst();
        }
    }
}
