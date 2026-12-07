package tn.fss.ferforge.common.rmi;

import java.rmi.Remote;
import java.rmi.RemoteException;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.common.dto.EnrollResult;
import tn.fss.ferforge.common.dto.SignedCommand;

/**
 * The organizer's remote interface (design F1, threat model T15), separate from the judges' one.
 * The organizer binds a key once with the bootstrap code; every later command is signed with it.
 *
 * <p>Commands and their arguments: {@code create-event} (eventId, title, teams [{id, name,
 * onTime}], grid), {@code issue-codes} (judges [{judgeId, ownTeam}], validityHours),
 * {@code revoke-code} (judgeId), {@code set-on-time} (teamId, onTime), {@code open-round}
 * (roundId, durationSeconds, optional teams, optional reviewersPerTeam: a plan of k reviewers per
 * team, design F9), {@code plan} (reviewersPerTeam, optional teams: a preview), {@code extend-round} (roundId, extraSeconds,
 * reason), {@code close-round} (roundId), {@code status} (none), {@code progress} (none),
 * {@code fairness} (roundId: flags and a report, changes nothing), {@code choose-ranking} (roundId,
 * ranking raw or adjusted, reportHash, reason: design F12).
 */
public interface OrganizerService extends Remote {

    String JNDI_NAME = "FerForge.OrganizerService";

    /**
     * Binds the organizer's key to a space: the server owner's bootstrap code opens the main space,
     * and the one-time code made by {@code create-space} opens the space it was made for. The answer
     * names the space.
     */
    EnrollResult enrollOrganizer(String bootstrapCode, String publicKeyBase64) throws RemoteException;

    /** A command of the space's own organizer; another space's key is refused. */
    CommandResult run(String spaceId, SignedCommand command) throws RemoteException;
}
