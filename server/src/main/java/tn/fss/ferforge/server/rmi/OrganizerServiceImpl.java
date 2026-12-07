package tn.fss.ferforge.server.rmi;

import java.rmi.RemoteException;
import java.rmi.server.UnicastRemoteObject;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.common.dto.EnrollResult;
import tn.fss.ferforge.common.dto.SignedCommand;
import tn.fss.ferforge.common.rmi.OrganizerService;
import tn.fss.ferforge.server.ai.CommentChecks;
import tn.fss.ferforge.server.ai.DigestService;
import tn.fss.ferforge.server.ai.SummaryService;
import tn.fss.ferforge.server.core.Engine;
import tn.fss.ferforge.server.fairness.FairnessService;

/**
 * The organizer's remote object, separate from the judges' one (threat model T15). It shares the
 * service port; every command is checked by its space's {@link Engine} against that space's
 * organizer key, so one organizer's key is refused in another organizer's space.
 */
public final class OrganizerServiceImpl extends UnicastRemoteObject implements OrganizerService {

    private final transient Routes routes;

    public OrganizerServiceImpl(int port, Engine engine, FairnessService fairness) throws RemoteException {
        this(port, engine, fairness, DigestService.off(), SummaryService.off());
    }

    public OrganizerServiceImpl(int port, Engine engine, FairnessService fairness, DigestService digests,
                                SummaryService summaries) throws RemoteException {
        this(port, Routes.single(new Routes.Target("main", engine, fairness, digests, summaries,
                new CommentChecks(engine::roundView, engine::publicKeyOf, null, Runnable::run))));
    }

    public OrganizerServiceImpl(int port, Routes routes) throws RemoteException {
        super(port);
        this.routes = routes;
    }

    @Override
    public EnrollResult enrollOrganizer(String bootstrapCode, String publicKeyBase64) {
        Routes.Target target = routes.forOrganizerCode(bootstrapCode);
        return target.engine().enrollOrganizer(bootstrapCode, publicKeyBase64, ScoreServiceImpl.clientHost()).inSpace(target.spaceId());
    }

    @Override
    public CommandResult run(String spaceId, SignedCommand command) {
        Routes.Target target = routes.space(spaceId).orElse(null);
        if (target == null) {
            return CommandResult.refused("unknown space");
        }
        CommandResult result = target.engine().run(command);
        // the engine checked the signature; the analysis and the AI helpers are slow, so they run outside the engine's lock
        if (!result.ok()) {
            return result;
        }
        return switch (command.name()) {
            case "fairness" -> target.fairness().analyse(result.data().get("roundId"));
            case "digest" -> target.digests().draft(result.data().get("roundId"), result.data().get("teamId"));
            case "summary" -> target.summaries().summarize(result.data().get("roundId"));
            // who is here, for this space's organizer only (its signature was checked above); never on a shared topic
            case "presence" -> CommandResult.done("presence", java.util.Map.of("presence", target.presence().get()));
            default -> result;
        };
    }
}
