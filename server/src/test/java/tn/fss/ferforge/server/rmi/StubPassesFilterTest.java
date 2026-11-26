package tn.fss.ferforge.server.rmi;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputFilter;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.rmi.server.RemoteObject;
import java.rmi.server.UnicastRemoteObject;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.dto.EnrollResult;
import tn.fss.ferforge.common.dto.Receipt;
import tn.fss.ferforge.common.dto.RoundView;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.common.rmi.ScoreService;
import tn.fss.ferforge.common.security.SerialFilters;

/**
 * Threat model T1: the allow-list must refuse unknown classes but let the remote stub through,
 * otherwise a client cannot even look the service up. Names every refused class on failure.
 */
class StubPassesFilterTest {

    /** A minimal remote object, enough to obtain a real stub. */
    static final class Dummy extends UnicastRemoteObject implements ScoreService {
        Dummy() throws java.rmi.RemoteException {
            super(0);
        }

        @Override
        public RoundView currentRound() {
            return null;
        }

        @Override
        public EnrollResult enroll(String code, String key, String name) {
            return null;
        }

        @Override
        public Receipt submit(SignedScore score) {
            return null;
        }
    }

    @Test
    void theRemoteStubPassesTheAllowList() throws Exception {
        Dummy dummy = new Dummy();
        try {
            var bytes = new ByteArrayOutputStream();
            try (var out = new ObjectOutputStream(bytes)) {
                out.writeObject(RemoteObject.toStub(dummy));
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
                // the list below says which class was refused
            }
            assertEquals(List.of(), refused, "classes refused by the filter while reading the stub");
        } finally {
            UnicastRemoteObject.unexportObject(dummy, true);
        }
    }
}
