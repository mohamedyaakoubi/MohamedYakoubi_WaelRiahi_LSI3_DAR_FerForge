package tn.fss.ferforge.server.rmi;

import java.rmi.RemoteException;
import java.rmi.server.UnicastRemoteObject;
import tn.fss.ferforge.common.dto.CheckAnswer;
import tn.fss.ferforge.common.dto.CheckRequest;
import tn.fss.ferforge.common.rmi.AiService;
import tn.fss.ferforge.server.ai.CommentChecks;

/** The remote object behind the judges' optional AI helper, on the same private port as the others (threat model T1). */
public final class AiServiceImpl extends UnicastRemoteObject implements AiService {

    private final transient Routes routes;

    public AiServiceImpl(int port, CommentChecks checks) throws RemoteException {
        this(port, Routes.single(new Routes.Target("main", null, null, null, null, checks)));
    }

    public AiServiceImpl(int port, Routes routes) throws RemoteException {
        super(port);
        this.routes = routes;
    }

    @Override
    public CheckAnswer checkComment(String spaceId, CheckRequest request) {
        return routes.space(spaceId).map(t -> t.checks().check(request)).orElseGet(() -> CheckAnswer.refused("unknown space"));
    }
}
