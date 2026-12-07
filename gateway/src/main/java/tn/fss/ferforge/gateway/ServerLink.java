package tn.fss.ferforge.gateway;

import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;
import tn.fss.ferforge.common.dto.CheckAnswer;
import tn.fss.ferforge.common.dto.CheckRequest;
import tn.fss.ferforge.common.dto.EnrollResult;
import tn.fss.ferforge.common.dto.Receipt;
import tn.fss.ferforge.common.dto.RoundView;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.common.rmi.AiService;
import tn.fss.ferforge.common.rmi.ScoreService;

/**
 * The gateway's calls to the score server, over RMI on the private network only (design section 3,
 * threat model T65; ASVS v5.0.0-15.2.2, 16.5.2). The gateway calls four methods and nothing else:
 * the round view, an enrollment, a submission and a comment check (design F14 a), the same ones a
 * judge's app calls. The comment check goes to the server's AI service, which checks the reviewer's
 * signature and caps the spending exactly as for the app. At most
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

    /** Finds the server's AI service. */
    interface AiLookup {
        AiService lookUp() throws Exception;
    }

    @FunctionalInterface
    private interface Call<S, T> {
        T on(S service) throws Exception;
    }

    static final int MAX_CALLS = 8;
    static final long ROUND_KEPT_NANOS = 1_000_000_000L;

    private final Lookup lookup;
    private final LongSupplier nanos;
    private final Semaphore calls = new Semaphore(MAX_CALLS);
    private final Duration limit;
    private final AtomicReference<ScoreService> service = new AtomicReference<>();
    private final AiLookup aiLookup;
    private final AtomicReference<AiService> ai = new AtomicReference<>();
    /** Each space's round view and when it was fetched; one entry per space the pages asked for. */
    private final java.util.Map<String, Object[]> rounds = new java.util.HashMap<>();

    ServerLink(Lookup lookup, Duration limit, LongSupplier nanos) {
        this(lookup, () -> {
            throw new IllegalStateException("no AI service");
        }, limit, nanos);
    }

    ServerLink(Lookup lookup, AiLookup aiLookup, Duration limit, LongSupplier nanos) {
        this.lookup = lookup;
        this.aiLookup = aiLookup;
        this.limit = limit;
        this.nanos = nanos;
    }

    RoundView round(String spaceId) throws Unavailable {
        synchronized (this) {
            Object[] kept = rounds.get(spaceId);
            if (kept != null && nanos.getAsLong() - (long) kept[1] < ROUND_KEPT_NANOS) {
                return (RoundView) kept[0];
            }
        }
        RoundView view = call(service, lookup::lookUp, s -> s.currentRound(spaceId));
        synchronized (this) {
            rounds.put(spaceId, new Object[] {view, nanos.getAsLong()});
        }
        return view;
    }

    EnrollResult enroll(String code, String publicKey) throws Unavailable {
        return call(service, lookup::lookUp, s -> s.enroll(code, publicKey));
    }

    Receipt submit(String spaceId, SignedScore score) throws Unavailable {
        Receipt receipt = call(service, lookup::lookUp, s -> s.submit(spaceId, score));
        synchronized (this) {
            rounds.remove(spaceId); // a refusal may mean the round changed: the next view is fresh
        }
        return receipt;
    }

    /** A reviewer's signed comment check, passed on unchanged; the browser asks again until it is ready. */
    CheckAnswer checkComment(String spaceId, CheckRequest request) throws Unavailable {
        return call(ai, aiLookup::lookUp, s -> s.checkComment(spaceId, request));
    }

    @FunctionalInterface
    private interface Find<S> {
        S find() throws Exception;
    }

    /**
     * Runs one call with a time limit. The place of a call that hangs is given back only when the call
     * really ends, so calls to a server that stopped answering never pile up beyond the limit.
     */
    private <S, T> T call(AtomicReference<S> service, Find<S> lookup, Call<S, T> call) throws Unavailable {
        if (!calls.tryAcquire()) {
            throw new Unavailable("the gateway is busy; try again in a moment");
        }
        FutureTask<T> task = new FutureTask<>(() -> {
            try {
                S s = service.get();
                if (s == null) {
                    s = lookup.find();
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
