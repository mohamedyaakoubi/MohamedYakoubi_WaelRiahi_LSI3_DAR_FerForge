package tn.fss.ferforge.judge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.ServerSocket;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.crypto.ClientIdentity;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.rmi.ScoreService;

/** F2, F18 and the course's TP5: the judge app finds the score service through JNDI over an RMI registry. */
class JudgeClientRmiTest {

    @Test
    void theClientFindsTheServiceThroughJndiAndTalksToItOverRmi() throws Exception {
        int port;
        try (ServerSocket free = new ServerSocket(0)) {
            port = free.getLocalPort();
        }
        Registry registry = LocateRegistry.createRegistry(port);
        FakeScoreService server = new FakeScoreService();
        ScoreService stub = (ScoreService) UnicastRemoteObject.exportObject(server, 0);
        try {
            registry.rebind(ScoreService.JNDI_NAME, stub);
            JudgeClient client = JudgeClient.connect("localhost", port, ClientIdentity.inMemory());
            assertTrue(client.enroll("GOOD-CODE").accepted());
            assertTrue(client.send("team-a", Map.of("idea", 20), Feedback.none()).receiptVerified());
            assertEquals(1, server.submitted.size());
        } finally {
            UnicastRemoteObject.unexportObject(server, true);
            UnicastRemoteObject.unexportObject(registry, true);
        }
    }
}
