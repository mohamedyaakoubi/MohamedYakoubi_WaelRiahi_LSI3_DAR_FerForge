package tn.fss.ferforge.gateway;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.LongSupplier;

/**
 * One-time challenges for signed read requests (threat model T63, ADR 0018): 32 random bytes,
 * valid 60 seconds on the gateway's monotonic clock, used once. A reviewer's browser signs one to
 * prove it holds the reviewer's key; a captured request is worthless once its challenge is used or
 * expired. At most 10,000 are kept; when that many are live, no new one is given. Thread-safe.
 */
final class Challenges {

    static final long VALID_NANOS = 60_000_000_000L;
    static final int MAX_LIVE = 10_000;

    private final SecureRandom random = new SecureRandom();
    private final LongSupplier nanos;
    private final Map<String, Long> issuedAt = new HashMap<>();

    Challenges(LongSupplier nanos) {
        this.nanos = nanos;
    }

    /** A new challenge, or empty when too many are live. */
    synchronized Optional<String> issue() {
        long now = nanos.getAsLong();
        if (issuedAt.size() >= MAX_LIVE) {
            issuedAt.values().removeIf(at -> now - at >= VALID_NANOS);
            if (issuedAt.size() >= MAX_LIVE) {
                return Optional.empty();
            }
        }
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        issuedAt.put(challenge, now);
        return Optional.of(challenge);
    }

    /** True once for a challenge this gateway gave less than 60 seconds ago; it is then gone. */
    synchronized boolean use(String challenge) {
        Long at = issuedAt.remove(challenge);
        return at != null && nanos.getAsLong() - at < VALID_NANOS;
    }

    /** How many challenges are kept (for tests). */
    synchronized int kept() {
        return issuedAt.size();
    }
}
