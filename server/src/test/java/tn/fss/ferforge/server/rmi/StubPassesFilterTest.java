package tn.fss.ferforge.server.rmi;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputFilter;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.rmi.Remote;
import java.rmi.server.RemoteObject;
import java.rmi.server.UnicastRemoteObject;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.common.dto.EnrollResult;
import tn.fss.ferforge.common.dto.Receipt;
import tn.fss.ferforge.common.dto.RoundView;
import tn.fss.ferforge.common.dto.SignedCommand;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.common.rmi.OrganizerService;
import tn.fss.ferforge.common.rmi.ScoreService;
import tn.fss.ferforge.common.security.SerialFilters;

/**
 * Threat model T1: the allow-list must refuse unknown classes but let the remote stubs through,
 * otherwise a client cannot even look a service up. Names every refused class on failure.
 */
class StubPassesFilterTest {

    /** Minimal remote objects, enough to obtain real stubs. */
    static final class JudgeSide extends UnicastRemoteObject implements ScoreService {
        JudgeSide() throws java.rmi.RemoteException {
            super(0);
        }

        @Override
        public RoundView currentRound(String space) {
            return null;
        }

        @Override
        public EnrollResult enroll(String code, String key) {
            return null;
        }

        @Override
        public Receipt submit(String space, SignedScore score) {
            return null;
        }
    }

    static final class OrganizerSide extends UnicastRemoteObject implements OrganizerService {
        OrganizerSide() throws java.rmi.RemoteException {
            super(0);
        }

        @Override
        public EnrollResult enrollOrganizer(String code, String key) {
            return null;
        }

        @Override
        public CommandResult run(String space, SignedCommand command) {
            return null;
        }
    }

    private static List<String> refusedWhileReadingStubOf(Remote remote) throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var out = new ObjectOutputStream(bytes)) {
            out.writeObject(RemoteObject.toStub(remote));
        }
        List<String> refused = new ArrayList<>();
        ObjectInputFilter project = SerialFilters.filter();
        ObjectInputFilter recording = info -> {
            ObjectInputFilter.Status status = project.checkInput(info);
            if (status == ObjectInputFilter.Status.REJECTED && info.serialClass() != null) {
                refused.add(info.serialClass().getName());
            }
            return status;
        };
        try (var in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            in.setObjectInputFilter(recording);
            in.readObject();
        } catch (java.io.InvalidClassException expectedWhenRefused) {
            // the list says which class was refused
        }
        return refused;
    }

    @Test
    void bothRemoteStubsPassTheAllowList() throws Exception {
        JudgeSide judgeSide = new JudgeSide();
        OrganizerSide organizerSide = new OrganizerSide();
        try {
            assertEquals(List.of(), refusedWhileReadingStubOf(judgeSide), "refused while reading the judges' stub");
            assertEquals(List.of(), refusedWhileReadingStubOf(organizerSide), "refused while reading the organizer's stub");
        } finally {
            UnicastRemoteObject.unexportObject(judgeSide, true);
            UnicastRemoteObject.unexportObject(organizerSide, true);
        }
    }
}
