package tn.fss.ferforge.server.rmi;

import java.rmi.RemoteException;
import java.rmi.server.UnicastRemoteObject;
import tn.fss.ferforge.common.dto.CheckAnswer;
import tn.fss.ferforge.common.dto.CheckRequest;
import tn.fss.ferforge.common.rmi.AiService;
import tn.fss.ferforge.server.ai.CommentChecks;

/** The remote object behind the judges' optional AI helper, on the same private port as the others (threat model T1). */
public final class AiServiceImpl extends UnicastRemoteObject implements AiService {

    private final transient CommentChecks checks;

    public AiServiceImpl(int port, CommentChecks checks) throws RemoteException {
        super(port);
        this.checks = checks;
    }

    @Override
    public CheckAnswer checkComment(CheckRequest request) {
        return checks.check(request);
    }
}
