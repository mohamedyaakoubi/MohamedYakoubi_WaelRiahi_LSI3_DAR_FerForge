package tn.fss.ferforge.common.rmi;

import java.rmi.Remote;
import java.rmi.RemoteException;
import tn.fss.ferforge.common.dto.EnrollResult;
import tn.fss.ferforge.common.dto.Receipt;
import tn.fss.ferforge.common.dto.RoundView;
import tn.fss.ferforge.common.dto.SignedScore;

/**
 * The remote interface judges' apps call (design section 6). Refusals are answers, not
 * exceptions, so that only plain value types cross the network (threat model T1). Enrollment takes
 * no name: names never reach the server, so the record holds only the organizer's pseudonymous
 * judge ids (threat model T11).
 */
public interface ScoreService extends Remote {

    /** JNDI name under which the server binds this service. */
    String JNDI_NAME = "FerForge.ScoreService";

    RoundView currentRound() throws RemoteException;

    EnrollResult enroll(String enrollmentCode, String publicKeyBase64) throws RemoteException;

    Receipt submit(SignedScore score) throws RemoteException;
}
