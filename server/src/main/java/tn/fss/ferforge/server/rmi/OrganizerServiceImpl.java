package tn.fss.ferforge.server.rmi;

import java.rmi.RemoteException;
import java.rmi.server.UnicastRemoteObject;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.common.dto.EnrollResult;
import tn.fss.ferforge.common.dto.SignedCommand;
import tn.fss.ferforge.common.rmi.OrganizerService;
import tn.fss.ferforge.server.ai.DigestService;
import tn.fss.ferforge.server.ai.SummaryService;
import tn.fss.ferforge.server.core.Engine;
import tn.fss.ferforge.server.fairness.FairnessService;

/**
 * The organizer's remote object, separate from the judges' one (threat model T15). It shares the
 * service port; every command is checked by the {@link Engine} against the organizer's key.
 */
public final class OrganizerServiceImpl extends UnicastRemoteObject implements OrganizerService {

    private final transient Engine engine;
    private final transient FairnessService fairness;
    private final transient DigestService digests;
    private final transient SummaryService summaries;

    public OrganizerServiceImpl(int port, Engine engine, FairnessService fairness) throws RemoteException {
        this(port, engine, fairness, DigestService.off(), SummaryService.off());
    }

    public OrganizerServiceImpl(int port, Engine engine, FairnessService fairness, DigestService digests,
                                SummaryService summaries) throws RemoteException {
        super(port);
        this.engine = engine;
        this.fairness = fairness;
        this.digests = digests;
        this.summaries = summaries;
    }

    @Override
    public EnrollResult enrollOrganizer(String bootstrapCode, String publicKeyBase64) {
        return engine.enrollOrganizer(bootstrapCode, publicKeyBase64, ScoreServiceImpl.clientHost());
    }

    @Override
    public CommandResult run(SignedCommand command) {
        CommandResult result = engine.run(command);
        // the engine checked the signature; the analysis and the AI helpers are slow, so they run outside the engine's lock
        if (!result.ok()) {
            return result;
        }
        return switch (command.name()) {
            case "fairness" -> fairness.analyse(result.data().get("roundId"));
            case "digest" -> digests.draft(result.data().get("roundId"), result.data().get("teamId"));
            case "summary" -> summaries.summarize(result.data().get("roundId"));
            default -> result;
        };
    }
}
