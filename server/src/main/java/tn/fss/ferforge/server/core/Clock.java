package tn.fss.ferforge.server.core;

/**
 * The server's two clocks (ADR 0006): monotonic time decides deadlines and never moves backwards
 * or jumps when the system date changes; wall time is only recorded for display.
 */
public interface Clock {

    long monotonicNanos();

    long wallMillis();

    Clock SYSTEM = new Clock() {
        @Override
        public long monotonicNanos() {
            return System.nanoTime();
        }

        @Override
        public long wallMillis() {
            return System.currentTimeMillis();
        }
    };
}
