package tn.fss.ferforge.server.rmi;

import java.rmi.RemoteException;
import java.rmi.server.RemoteServer;
import java.rmi.server.ServerNotActiveException;
import java.rmi.server.UnicastRemoteObject;
import tn.fss.ferforge.common.dto.EnrollResult;
import tn.fss.ferforge.common.dto.Receipt;
import tn.fss.ferforge.common.dto.RoundView;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.common.rmi.ScoreService;
import tn.fss.ferforge.server.core.Engine;

/**
 * The remote object judges' apps call. It is exported on a fixed port so that the port is known in
 * advance and can be kept private (threat model T1). All rules live in {@link Engine}.
 */
public final class ScoreServiceImpl extends UnicastRemoteObject implements ScoreService {

    private final transient Engine engine;

    public ScoreServiceImpl(int port, Engine engine) throws RemoteException {
        super(port);
        this.engine = engine;
    }

    @Override
    public RoundView currentRound() {
        return engine.roundView();
    }

    @Override
    public EnrollResult enroll(String enrollmentCode, String publicKeyBase64) {
        return engine.enrollJudge(enrollmentCode, publicKeyBase64, clientHost());
    }

    @Override
    public Receipt submit(SignedScore score) {
        return engine.submit(score);
    }

    /** The caller's address, for counting failed enrollment attempts (threat model T23). */
    static String clientHost() {
        try {
            return RemoteServer.getClientHost();
        } catch (ServerNotActiveException e) {
            return "local"; // called in the same process, as in tests
        }
    }
}
