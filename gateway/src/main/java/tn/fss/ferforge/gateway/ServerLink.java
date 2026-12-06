package tn.fss.ferforge.gateway;

import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;
import tn.fss.ferforge.common.dto.EnrollResult;
import tn.fss.ferforge.common.dto.Receipt;
import tn.fss.ferforge.common.dto.RoundView;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.common.rmi.ScoreService;

/**
 * The gateway's calls to the score server, over RMI on the private network only (design section 3,
 * threat model T65; ASVS v5.0.0-15.2.2, 16.5.2). The gateway calls three methods and nothing else:
 * the round view, an enrollment and a submission, the same ones a judge's app calls. At most
 * {@link #MAX_CALLS} calls run at once, and the next one is refused at once instead of queuing, so
 * a flood of web requests never piles up on the server. The round view is kept for one second. After
 * a failed call the service is looked up again through JNDI, as the judge app does (S3).
 */
final class ServerLink {

    /** The server cannot answer now; the reason is safe to show. */
    static final class Unavailable extends Exception {
        Unavailable(String reason) {
            super(reason);
        }
    }

    /** Finds the service, for example through JNDI over the RMI registry. */
    interface Lookup {
        ScoreService lookUp() throws Exception;
    }

    @FunctionalInterface
    private interface Call<T> {
        T on(ScoreService service) throws Exception;
    }

    static final int MAX_CALLS = 8;
    static final long ROUND_KEPT_NANOS = 1_000_000_000L;

    private final Lookup lookup;
    private final LongSupplier nanos;
    private final Semaphore calls = new Semaphore(MAX_CALLS);
    private final Duration limit;
    private final AtomicReference<ScoreService> service = new AtomicReference<>();
    private RoundView round;
    private long roundAtNanos;

    ServerLink(Lookup lookup, Duration limit, LongSupplier nanos) {
        this.lookup = lookup;
        this.limit = limit;
        this.nanos = nanos;
    }

    RoundView round() throws Unavailable {
        synchronized (this) {
            if (round != null && nanos.getAsLong() - roundAtNanos < ROUND_KEPT_NANOS) {
                return round;
            }
        }
        RoundView view = call(ScoreService::currentRound);
        synchronized (this) {
            round = view;
            roundAtNanos = nanos.getAsLong();
        }
        return view;
    }

    EnrollResult enroll(String code, String publicKey) throws Unavailable {
        return call(s -> s.enroll(code, publicKey));
    }

    Receipt submit(SignedScore score) throws Unavailable {
        Receipt receipt = call(s -> s.submit(score));
        synchronized (this) {
            round = null; // a refusal may mean the round changed: the next view is fresh
        }
        return receipt;
    }

    /**
     * Runs one call with a time limit. The place of a call that hangs is given back only when the call
     * really ends, so calls to a server that stopped answering never pile up beyond the limit.
     */
    private <T> T call(Call<T> call) throws Unavailable {
        if (!calls.tryAcquire()) {
            throw new Unavailable("the gateway is busy; try again in a moment");
        }
        FutureTask<T> task = new FutureTask<>(() -> {
            try {
                ScoreService s = service.get();
                if (s == null) {
                    s = lookup.lookUp();
                    service.set(s);
                }
                return call.on(s);
            } finally {
                calls.release();
            }
        });
        Thread.ofVirtual().start(task);
        try {
            return task.get(limit.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Unavailable("the gateway is stopping");
        } catch (ExecutionException | TimeoutException e) {
            service.set(null); // the next call looks the service up again
            throw new Unavailable("the score server cannot be reached; try again");
        }
    }
}
