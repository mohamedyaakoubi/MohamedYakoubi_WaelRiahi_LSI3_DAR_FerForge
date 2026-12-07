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

    /** The open or last round of a space ({@code tn.fss.ferforge.common.space.SpaceIds}); an unknown space has none. */
    RoundView currentRound(String spaceId) throws RemoteException;

    /** A code belongs to one space; the answer names it, and the app names it in every later call. */
    EnrollResult enroll(String enrollmentCode, String publicKeyBase64) throws RemoteException;

    Receipt submit(String spaceId, SignedScore score) throws RemoteException;
}
