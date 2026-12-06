package tn.fss.ferforge.server.rmi;

import java.rmi.RemoteException;
import java.rmi.server.UnicastRemoteObject;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.common.dto.EnrollResult;
import tn.fss.ferforge.common.dto.SignedCommand;
import tn.fss.ferforge.common.rmi.OrganizerService;
import tn.fss.ferforge.server.core.Engine;
import tn.fss.ferforge.server.fairness.FairnessService;

/**
 * The organizer's remote object, separate from the judges' one (threat model T15). It shares the
 * service port; every command is checked by the {@link Engine} against the organizer's key.
 */
public final class OrganizerServiceImpl extends UnicastRemoteObject implements OrganizerService {

    private final transient Engine engine;
    private final transient FairnessService fairness;

    public OrganizerServiceImpl(int port, Engine engine, FairnessService fairness) throws RemoteException {
        super(port);
        this.engine = engine;
        this.fairness = fairness;
    }

    @Override
    public EnrollResult enrollOrganizer(String bootstrapCode, String publicKeyBase64) {
        return engine.enrollOrganizer(bootstrapCode, publicKeyBase64, ScoreServiceImpl.clientHost());
    }

    @Override
    public CommandResult run(SignedCommand command) {
        CommandResult result = engine.run(command);
        // the engine checked the signature; the analysis is slow, so it runs outside the engine's lock
        return result.ok() && command.name().equals("fairness") ? fairness.analyse(result.data().get("roundId")) : result;
    }
}
