package tn.fss.ferforge.common.rmi;

import java.rmi.Remote;
import java.rmi.RemoteException;
import tn.fss.ferforge.common.dto.CheckAnswer;
import tn.fss.ferforge.common.dto.CheckRequest;

/**
 * The optional AI helper for judges (design F14 a), apart from {@link ScoreService}: scoring never
 * depends on it. A call answers at once. The model may think for longer than a remote call may
 * last, so the app sends the same request again until the answer is ready; a repeat costs nothing.
 */
public interface AiService extends Remote {

    /** JNDI name under which the server binds this service. */
    String JNDI_NAME = "FerForge.AiService";

    CheckAnswer checkComment(String spaceId, CheckRequest request) throws RemoteException;
}
