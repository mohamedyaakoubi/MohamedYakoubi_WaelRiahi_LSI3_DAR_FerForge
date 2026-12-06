package tn.fss.ferforge.gateway;

import java.util.function.LongSupplier;

/**
 * Limits failed enrollments made through the web (threat model T69). Every web enrollment reaches
 * the score server from the gateway's one address, and the server blocks an address after 10
 * failures in a minute (T23). So the gateway stops earlier: at 5 failures a minute for one client
 * address, and at 8 a minute for all clients together. Attempts still waiting for the server count
 * against the 8 as if they would fail, so even many attempts at once never reach the server's limit
 * and one person's wrong codes never lock every web reviewer out. Thread-safe.
 */
final class EnrollGuard {

    static final int PER_ADDRESS_PER_MINUTE = 5;
    static final int TOTAL_PER_MINUTE = 8;
    private static final long MINUTE_NANOS = 60_000_000_000L;
    private static final String ALL = "*all*";

    private final RateLimiter perAddress;
    private final RateLimiter total;
    private int waiting;

    EnrollGuard(LongSupplier nanos) {
        this.perAddress = new RateLimiter(PER_ADDRESS_PER_MINUTE, MINUTE_NANOS, 10_000, nanos);
        this.total = new RateLimiter(TOTAL_PER_MINUTE, MINUTE_NANOS, 1, nanos);
    }

    /**
     * Starts an attempt: false when this address, or the gateway as a whole, has had too many
     * failures this minute (counting the attempts still waiting). Each true must be followed by
     * {@link #finish}.
     */
    synchronized boolean start(String address) {
        if (perAddress.full(address) || total.count(ALL) + waiting >= TOTAL_PER_MINUTE) {
            return false;
        }
        waiting++;
        return true;
    }

    /** Ends an attempt; a refused one counts for this address and for the whole gateway. */
    synchronized void finish(String address, boolean failed) {
        waiting--;
        if (failed) {
            perAddress.add(address);
            total.add(ALL);
        }
    }
}
