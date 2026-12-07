package tn.fss.ferforge.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.rmi.ConnectException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import javax.naming.CommunicationException;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.crypto.ClientIdentity;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.common.dto.EnrollResult;
import tn.fss.ferforge.common.dto.SignedCommand;
import tn.fss.ferforge.common.rmi.OrganizerService;
import tn.fss.ferforge.organizer.OrganizerClient;

/**
 * F17 and the S4 failure rows: after the server restarts, the console's old remote reference no
 * longer answers, so the call after a failure looks the service up again, as the judge app does.
 */
class ConsoleConnectionTest {

    private final ClientIdentity identity = ClientIdentity.inMemory();

    /** Answers until it is stopped, like a remote object whose server restarted. */
    private static final class Server implements OrganizerService {
        volatile boolean up = true;

        @Override
        public EnrollResult enrollOrganizer(String code, String key) throws ConnectException {
            if (!up) {
                throw new ConnectException("connection refused");
            }
            return new EnrollResult(true, "organizer", "");
        }

        @Override
        public CommandResult run(String space, SignedCommand command) throws ConnectException {
            if (!up) {
                throw new ConnectException("connection refused");
            }
            return CommandResult.done("ok", Map.of());
        }
    }

    @Test
    void afterAFailedCallTheNextOneLooksTheServiceUpAgain() throws Exception {
        Server before = new Server();
        Deque<Server> lookUps = new ArrayDeque<>(List.of(before, new Server()));
        ConsoleConnection connection = new ConsoleConnection(() -> OrganizerClient.over(lookUps.pop(), identity));
        assertTrue(connection.send("status", Map.of()).ok());
        assertTrue(connection.send("progress", Map.of()).ok());
        assertEquals(1, lookUps.size(), "looked up once, at the first call, not at every call");
        before.up = false; // the server restarted: the old reference no longer answers
        assertThrows(ConnectException.class, () -> connection.send("status", Map.of()));
        assertTrue(connection.send("status", Map.of()).ok(), "the call after the failure looked the service up again");
        assertTrue(lookUps.isEmpty());
    }

    @Test
    void enrollingGoesThroughTheSameConnection() throws Exception {
        Server gone = new Server();
        gone.up = false;
        Deque<Server> lookUps = new ArrayDeque<>(List.of(gone, new Server()));
        ConsoleConnection connection = new ConsoleConnection(() -> OrganizerClient.over(lookUps.pop(), identity));
        assertThrows(ConnectException.class, () -> connection.enroll("ABCD"));
        assertTrue(connection.enroll("ABCD").accepted());
    }

    @Test
    void aFailedLookUpIsTriedAgainAtTheNextCall() throws Exception {
        AtomicInteger tries = new AtomicInteger();
        ConsoleConnection connection = new ConsoleConnection(() -> {
            if (tries.incrementAndGet() == 1) {
                throw new CommunicationException("the registry does not answer yet");
            }
            return OrganizerClient.over(new Server(), identity);
        });
        assertThrows(CommunicationException.class, () -> connection.send("status", Map.of()));
        assertTrue(connection.send("status", Map.of()).ok());
        assertEquals(2, tries.get());
    }
}
