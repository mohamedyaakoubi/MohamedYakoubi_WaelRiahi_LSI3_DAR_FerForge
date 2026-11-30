package tn.fss.ferforge.judge;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Runs delivery passes on one background thread (ADR 0014): at once when an evaluation is added,
 * otherwise after the wait the last pass asked for. The window is told after each pass. Once
 * closed, it plans nothing more: a late click or a pass that was running is ignored.
 */
final class DeliveryLoop implements AutoCloseable {

    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "judge-delivery");
        thread.setDaemon(true);
        return thread;
    });
    private final Delivery delivery;
    private final Runnable afterPass;
    private ScheduledFuture<?> next;
    private long nextAtMillis;

    DeliveryLoop(Delivery delivery, Runnable afterPass) {
        this.delivery = delivery;
        this.afterPass = afterPass;
    }

    /** Sends now: an evaluation was just added, or the network is back. */
    synchronized void wake() {
        schedule(0);
    }

    /** When the next pass is planned (wall clock, for the screen), or 0 when none is planned. */
    synchronized long nextAtMillis() {
        return next == null || next.isDone() ? 0 : nextAtMillis;
    }

    private synchronized void schedule(long delayMillis) {
        if (executor.isShutdown()) {
            return;
        }
        if (next != null) {
            next.cancel(false);
        }
        nextAtMillis = System.currentTimeMillis() + delayMillis;
        next = executor.schedule(this::pass, delayMillis, TimeUnit.MILLISECONDS);
    }

    private void pass() {
        long wait = delivery.sendWaiting();
        if (wait > 0) {
            schedule(wait);
        }
        afterPass.run();
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }
}
