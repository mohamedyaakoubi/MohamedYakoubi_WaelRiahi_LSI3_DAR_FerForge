package tn.fss.ferforge.server.offsite;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import tn.fss.ferforge.server.core.FeedbackStore;
import tn.fss.ferforge.server.core.Journal;

/**
 * Copies the record and the words of each score to Neon (design N3, N7; threat model T46, T47).
 * It runs on a thread of its own, after the receipts: the live path never waits for it. It calls
 * Neon only when the record has grown, so Neon can scale to zero between rounds. After a failure
 * it waits 1 s, then twice as long each time up to 60 s, and reads again where the copy stands.
 * A copy that holds something this server did not write stops the copying, with the reason in
 * {@link #state()}: two versions of an event must be looked at by a person, not merged.
 */
public final class OffsiteCopy implements AutoCloseable {

    static final int BATCH = 500;
    private static final long MAX_WAIT_MILLIS = 60_000;

    private final Journal journal;
    private final FeedbackStore feedback;
    private final OffsiteStore store;
    private final int batch;
    private final ScheduledExecutorService ticker = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "offsite-copy");
        thread.setDaemon(true);
        return thread;
    });
    private long next = -1; // the next position to copy; -1 until the copy was asked where it stands
    private long waitMillis;
    private long notBefore;
    private boolean stopped;
    private volatile String state = "not started";

    OffsiteCopy(Journal journal, FeedbackStore feedback, OffsiteStore store, int batch) {
        this.journal = journal;
        this.feedback = feedback;
        this.store = store;
        this.batch = batch;
    }

    /** Starts copying every 2 s on its own thread. */
    public static OffsiteCopy start(Journal journal, FeedbackStore feedback, OffsiteStore store) {
        OffsiteCopy copy = new OffsiteCopy(journal, feedback, store, BATCH);
        copy.ticker.scheduleWithFixedDelay(() -> copy.tick(System.currentTimeMillis()), 0, 2, TimeUnit.SECONDS);
        return copy;
    }

    /** Where the copy stands, in words for the organizer and the server's log. */
    public String state() {
        return state;
    }

    synchronized void tick(long nowMillis) {
        if (stopped || nowMillis < notBefore || (next >= 0 && next >= journal.size())) {
            return;
        }
        try {
            if (next < 0) {
                next = store.nextPosition();
                if (next > journal.size()) {
                    stop("the copy holds " + next + " records, this server only " + journal.size());
                    return;
                }
            }
            List<Journal.Entry> entries = journal.from(next, batch);
            if (entries.isEmpty()) {
                return;
            }
            List<OffsiteStore.RecordLine> records = new ArrayList<>();
            List<OffsiteStore.CommentLine> comments = new ArrayList<>();
            for (Journal.Entry entry : entries) {
                records.add(new OffsiteStore.RecordLine(entry.position(), entry.hash(), Journal.line(entry)));
                if ("score".equals(entry.type()) && entry.payload().get("scoreId") instanceof String scoreId) {
                    feedback.lineOf(scoreId).ifPresent(line -> comments.add(new OffsiteStore.CommentLine(scoreId, line)));
                }
            }
            store.write(records, comments);
            next = entries.get(entries.size() - 1).position() + 1;
            waitMillis = 0;
            report("copied up to record " + (next - 1));
        } catch (OffsiteStore.OffsiteMismatch e) {
            stop(e.getMessage());
        } catch (Exception e) {
            next = -1; // after a failure, ask again where the copy stands
            waitMillis = waitMillis == 0 ? 1_000 : Math.min(waitMillis * 2, MAX_WAIT_MILLIS);
            notBefore = nowMillis + waitMillis;
            // only the kind of error: a driver message may name the host or the user
            report("Neon does not answer; next try in " + waitMillis / 1000 + " s (" + e.getClass().getSimpleName() + ")");
        }
    }

    private void stop(String reason) {
        stopped = true;
        report("stopped: " + reason);
    }

    private void report(String now) {
        if (!now.equals(state)) {
            System.out.println("Off-site copy: " + now);
        }
        state = now;
    }

    @Override
    public void close() {
        ticker.shutdownNow();
    }
}
