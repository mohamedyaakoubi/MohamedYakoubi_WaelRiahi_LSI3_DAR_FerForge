package tn.fss.ferforge.console;

import java.rmi.RemoteException;
import java.util.Map;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.common.dto.EnrollResult;
import tn.fss.ferforge.organizer.OrganizerClient;

/**
 * The console's link to the organizer's service (design F17 and section 12; threat model, section
 * 4g). It looks the service up at the first call and again after a failed call, because a
 * restarted server no longer answers on the old remote reference; the judge app does the same.
 * Calls go one at a time.
 */
final class ConsoleConnection {

    /** Looks the organizer's service up (JNDI over the RMI registry). */
    @FunctionalInterface
    interface LookUp {
        OrganizerClient lookUp() throws Exception;
    }

    private final LookUp lookUp;
    private OrganizerClient client;

    ConsoleConnection(LookUp lookUp) {
        this.lookUp = lookUp;
    }

    /** Sends one signed command. */
    synchronized CommandResult send(String name, Map<String, Object> args) throws Exception {
        OrganizerClient current = current();
        try {
            return current.command(name, args);
        } catch (RemoteException e) {
            client = null; // the server may have restarted: the next call looks it up again
            throw e;
        }
    }

    /** Binds the organizer's key with the bootstrap code, once. */
    synchronized EnrollResult enroll(String bootstrapCode) throws Exception {
        OrganizerClient current = current();
        try {
            return current.enroll(bootstrapCode);
        } catch (RemoteException e) {
            client = null;
            throw e;
        }
    }

    private OrganizerClient current() throws Exception {
        if (client == null) {
            client = lookUp.lookUp();
        }
        return client;
    }
}
