package tn.fss.ferforge.server.core;

import java.util.concurrent.atomic.AtomicLong;

/** A clock the tests move by hand: monotonic time and wall time are separate, as on a real machine. */
final class FakeClock implements Clock {

    private final AtomicLong monotonic = new AtomicLong(1_000_000_000L);
    private final AtomicLong wall = new AtomicLong(1_764_000_000_000L);

    @Override
    public long monotonicNanos() {
        return monotonic.get();
    }

    @Override
    public long wallMillis() {
        return wall.get();
    }

    void advanceSeconds(long seconds) {
        monotonic.addAndGet(seconds * 1_000_000_000L);
        wall.addAndGet(seconds * 1000L);
    }

    void advanceNanos(long nanos) {
        monotonic.addAndGet(nanos);
        wall.addAndGet(nanos / 1_000_000L);
    }

    /** Someone changes the system date: only the wall clock moves. */
    void changeSystemDateByHours(long hours) {
        wall.addAndGet(hours * 3_600_000L);
    }
}
