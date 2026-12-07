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
import tn.fss.ferforge.server.ai.CommentChecks;
import tn.fss.ferforge.server.ai.DigestService;
import tn.fss.ferforge.server.ai.SummaryService;
import tn.fss.ferforge.server.core.Engine;
import tn.fss.ferforge.server.fairness.FairnessService;

/**
 * The remote object judges' apps call. It is exported on a fixed port so that the port is known in
 * advance and can be kept private (threat model T1). All rules live in each space's {@link Engine};
 * this object only finds the space: by the code at enrollment, by the space id afterwards.
 */
public final class ScoreServiceImpl extends UnicastRemoteObject implements ScoreService {

    private final transient Routes routes;

    public ScoreServiceImpl(int port, Engine engine) throws RemoteException {
        this(port, Routes.single(new Routes.Target("main", engine, FairnessService.off(), DigestService.off(), SummaryService.off(),
                new CommentChecks(engine::roundView, engine::publicKeyOf, null, Runnable::run))));
    }

    public ScoreServiceImpl(int port, Routes routes) throws RemoteException {
        super(port);
        this.routes = routes;
    }

    @Override
    public RoundView currentRound(String spaceId) {
        // an unknown space has no round; the server key is the same in every space
        return routes.space(spaceId).map(t -> t.engine().roundView())
                .orElseGet(() -> RoundView.none(routes.space("main").map(t -> t.engine().roundView().serverPublicKey()).orElse("")));
    }

    @Override
    public EnrollResult enroll(String enrollmentCode, String publicKeyBase64) {
        Routes.Target target = routes.forJudgeCode(enrollmentCode);
        return target.engine().enrollJudge(enrollmentCode, publicKeyBase64, clientHost()).inSpace(target.spaceId());
    }

    @Override
    public Receipt submit(String spaceId, SignedScore score) {
        return routes.space(spaceId).map(t -> t.engine().submit(score))
                .orElseGet(() -> Receipt.rejected(score == null ? "" : score.scoreId(), "unknown space"));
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
