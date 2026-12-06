package tn.fss.ferforge.server.anchor;

import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import tn.fss.ferforge.common.record.Anchor;
import tn.fss.ferforge.server.core.Journal;

/**
 * Puts the record's head fingerprint on the Hedera testnet (design F11; threat model T50, T52):
 * at most every {@value #EVERY_MILLIS} ms while the record grows, and at once after a round opens,
 * is extended or closes. One anchor covers every record before it. It runs on its own thread after
 * the receipts; after a failure it waits 1 s, then twice as long each time up to 60 s.
 */
public final class AnchorWorker implements AutoCloseable {

    static final long EVERY_MILLIS = 10_000;
    private static final long MAX_WAIT_MILLIS = 60_000;
    private static final Set<String> AT_ONCE = Set.of("round-opened", "round-extended", "round-closed");

    private final Journal journal;
    private final String event;
    private final AnchorSender sender;
    private final ScheduledExecutorService ticker = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "anchor-worker");
        thread.setDaemon(true);
        return thread;
    });
    private long anchored = -1;
    private long lastSentAt = Long.MIN_VALUE / 2;
    private long waitMillis;
    private long notBefore = Long.MIN_VALUE;
    private volatile String state = "not started";

    AnchorWorker(Journal journal, String event, AnchorSender sender) {
        this.journal = journal;
        this.event = event;
        this.sender = sender;
    }

    /** Starts anchoring every 2 s on its own thread. */
    public static AnchorWorker start(Journal journal, String event, AnchorSender sender) {
        AnchorWorker worker = new AnchorWorker(journal, event, sender);
        worker.ticker.scheduleWithFixedDelay(() -> worker.tick(System.currentTimeMillis()), 0, 2, TimeUnit.SECONDS);
        return worker;
    }

    /** What has been anchored, in words for the organizer and the server's log. */
    public String state() {
        return state;
    }

    synchronized void tick(long nowMillis) {
        int size = journal.size();
        if (size == 0) {
            report("nothing to anchor yet");
            return;
        }
        long head = size - 1;
        if (head <= anchored || nowMillis < notBefore) {
            return;
        }
        if (nowMillis < lastSentAt + EVERY_MILLIS && !roundEventSince(anchored + 1)) {
            return;
        }
        Journal.Entry last = journal.from(head, 1).get(0);
        try {
            long sequence = sender.send(new Anchor(event, head, last.hash()).toMessage());
            anchored = head;
            lastSentAt = nowMillis;
            waitMillis = 0;
            report("anchored up to record " + head + " (ledger message " + sequence + ")");
        } catch (Exception e) {
            waitMillis = waitMillis == 0 ? 1_000 : Math.min(waitMillis * 2, MAX_WAIT_MILLIS);
            notBefore = nowMillis + waitMillis;
            // the kind of error only: the SDK's text may hold account details
            report("Hedera does not answer; next try in " + waitMillis / 1000 + " s (" + e.getClass().getSimpleName() + ")");
        }
    }

    private boolean roundEventSince(long position) {
        List<Journal.Entry> entries = journal.from(position, Integer.MAX_VALUE);
        return entries.stream().anyMatch(e -> AT_ONCE.contains(e.type()));
    }

    private void report(String now) {
        if (!now.equals(state)) {
            System.out.println("Anchor: " + now);
        }
        state = now;
    }

    @Override
    public void close() {
        ticker.shutdownNow();
    }
}
