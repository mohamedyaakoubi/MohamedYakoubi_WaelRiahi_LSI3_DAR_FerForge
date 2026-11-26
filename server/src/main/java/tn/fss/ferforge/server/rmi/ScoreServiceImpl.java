package tn.fss.ferforge.server.rmi;

import java.rmi.RemoteException;
import java.rmi.server.UnicastRemoteObject;
import tn.fss.ferforge.common.dto.EnrollResult;
import tn.fss.ferforge.common.dto.Receipt;
import tn.fss.ferforge.common.dto.RoundView;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.common.rmi.ScoreService;
import tn.fss.ferforge.server.core.Clock;
import tn.fss.ferforge.server.core.JudgeRegistry;
import tn.fss.ferforge.server.core.Round;
import tn.fss.ferforge.server.core.Scoring;

/**
 * The remote object judges' apps call. It is exported on a fixed port so that the port is known in
 * advance and can be kept private (threat model T1). All rules live in {@link Scoring}.
 */
public final class ScoreServiceImpl extends UnicastRemoteObject implements ScoreService {

    private final transient Round round;
    private final transient JudgeRegistry judges;
    private final transient Scoring scoring;
    private final transient Clock clock;
    private final String serverPublicKey;

    public ScoreServiceImpl(int port, Round round, JudgeRegistry judges, Scoring scoring, Clock clock,
                            String serverPublicKey) throws RemoteException {
        super(port);
        this.round = round;
        this.judges = judges;
        this.scoring = scoring;
        this.clock = clock;
        this.serverPublicKey = serverPublicKey;
    }

    @Override
    public RoundView currentRound() {
        return new RoundView(round.id(), round.teams(), round.isOpen(clock), round.remainingMillis(clock), round.nonce(),
                serverPublicKey);
    }

    @Override
    public EnrollResult enroll(String enrollmentCode, String publicKeyBase64, String displayName) {
        return judges.enroll(enrollmentCode, publicKeyBase64, displayName);
    }

    @Override
    public Receipt submit(SignedScore score) {
        return scoring.submit(score);
    }
}
