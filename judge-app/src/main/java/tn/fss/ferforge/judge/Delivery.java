package tn.fss.ferforge.judge;

import java.io.IOException;
import java.rmi.NoSuchObjectException;
import java.rmi.RemoteException;
import java.util.function.DoubleSupplier;
import java.util.function.Supplier;
import javax.naming.NamingException;
import tn.fss.ferforge.common.dto.Receipt;
import tn.fss.ferforge.common.rmi.ScoreService;

/**
 * Sends the outbox (design F5, N7, ADR 0014; threat model T34 to T36): the oldest waiting
 * evaluation first, one at a time. A failed call leaves it waiting and the next pass comes later:
 * 1 s, then twice as long each time up to 30 s, plus up to a fifth more at random, so judges do not
 * all resend at the same moment after a cut. After a failure the service is looked up again
 * through JNDI, which also covers a server restart (remote references from before it stop
 * working). An evaluation becomes received only with a receipt that verifies with the pinned
 * server key; a resent one gets the server's first receipt, so it counts once. A "wait" answer
 * ({@link Receipt#BUSY}: the judge used up their allowance of calls, threat model T76) is not a
 * refusal: the evaluation stays waiting and the pass ends as after a failure.
 */
public final class Delivery {

    /** How the service is found again after a failure. */
    @FunctionalInterface
    public interface Lookup {
        ScoreService lookUp() throws Exception;
    }

    static final long FIRST_WAIT_MILLIS = 1_000;
    static final long LONGEST_WAIT_MILLIS = 30_000;

    private final Outbox outbox;
    private final Lookup lookup;
    private final Supplier<String> serverKey;
    private final DoubleSupplier random;
    private final Supplier<String> space;
    private ScoreService service;
    private int failuresInARow;
    private String problem = "";

    /**
     * @param service   the service already looked up, or null
     * @param serverKey the server key pinned at enrollment
     * @param random    numbers from 0 to 1 for the random part of each wait
     */
    public Delivery(Outbox outbox, ScoreService service, Lookup lookup, Supplier<String> serverKey, DoubleSupplier random) {
        this(outbox, service, lookup, serverKey, random, () -> tn.fss.ferforge.common.space.SpaceIds.MAIN);
    }

    /** @param space the space (tenant) the judge enrolled in */
    public Delivery(Outbox outbox, ScoreService service, Lookup lookup, Supplier<String> serverKey, DoubleSupplier random,
                    Supplier<String> space) {
        this.space = space;
        this.outbox = outbox;
        this.service = service;
        this.lookup = lookup;
        this.serverKey = serverKey;
        this.random = random;
    }

    /** Sends every waiting evaluation, oldest first, until a call fails; returns the wait before the next pass (0: none waits). */
    public synchronized long sendWaiting() {
        for (Outbox.Entry entry : outbox.waiting()) {
            try {
                if (service == null) {
                    service = lookup.lookUp();
                }
                outbox.tried(entry.scoreId());
                Receipt receipt = service.submit(space.get(), entry.score());
                if (!receipt.accepted() && Receipt.BUSY.equals(receipt.reason())) {
                    failuresInARow++;
                    problem = "the server asks to wait: too many calls";
                    return waitAfter(failuresInARow);
                }
                if (!receipt.accepted()) {
                    outbox.refused(entry.scoreId(), receipt.reason());
                } else if (receipt.scoreId().equals(entry.scoreId()) && JudgeClient.receiptIsGenuine(receipt, serverKey.get())) {
                    outbox.received(entry.scoreId(), receipt);
                } else {
                    outbox.unverified(entry.scoreId(), receipt, "the receipt is not signed by the server's key");
                }
            } catch (Exception failure) {
                service = null; // look the service up again before the next try
                failuresInARow++;
                problem = describe(failure);
                return waitAfter(failuresInARow);
            }
        }
        failuresInARow = 0;
        problem = "";
        return 0;
    }

    /** Empty while sends go through; otherwise what stopped the last pass. */
    public synchronized String problem() {
        return problem;
    }

    long waitAfter(int failures) {
        long base = Math.min(LONGEST_WAIT_MILLIS, FIRST_WAIT_MILLIS << Math.min(failures - 1, 5));
        return base + (long) (base * 0.2 * random.getAsDouble());
    }

    static String describe(Exception failure) {
        if (failure instanceof NoSuchObjectException) {
            return "the server restarted; looking it up again";
        }
        if (failure instanceof RemoteException || failure instanceof NamingException) {
            return "the server cannot be reached";
        }
        if (failure instanceof IOException) {
            return "the outbox could not be saved: " + failure.getMessage();
        }
        return "unexpected problem: " + failure.getClass().getSimpleName();
    }
}
