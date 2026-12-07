package tn.fss.ferforge.gateway;

import java.rmi.RemoteException;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import tn.fss.ferforge.common.dto.EnrollResult;
import tn.fss.ferforge.common.dto.Receipt;
import tn.fss.ferforge.common.dto.RoundView;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.common.dto.TeamView;
import tn.fss.ferforge.common.rmi.ScoreService;

/** A score service in memory that can refuse, fail or hang. */
final class FakeScoreService implements ScoreService {

    final AtomicInteger rounds = new AtomicInteger();
    final AtomicInteger enrollments = new AtomicInteger();
    volatile RemoteException failure;
    volatile CountDownLatch hang;
    volatile boolean open = true;
    volatile EnrollResult enrollment = new EnrollResult(false, "", "unknown or used code");
    volatile Receipt receipt;
    volatile SignedScore submitted;

    @Override
    public RoundView currentRound(String space) throws RemoteException {
        rounds.incrementAndGet();
        trouble();
        return new RoundView("R2", List.of(new TeamView("team-01", "Team 1")), open, 1234, "nonce", "server-key", null);
    }

    @Override
    public EnrollResult enroll(String code, String publicKey) throws RemoteException {
        enrollments.incrementAndGet();
        trouble();
        return enrollment;
    }

    @Override
    public Receipt submit(String space, SignedScore score) throws RemoteException {
        trouble();
        submitted = score;
        return receipt;
    }

    private void trouble() throws RemoteException {
        if (failure != null) {
            throw failure;
        }
        if (hang != null) {
            try {
                hang.await();
            } catch (InterruptedException e) {
                throw new RemoteException("interrupted");
            }
        }
    }
}
