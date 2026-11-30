package tn.fss.ferforge.judge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.nio.file.Path;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.crypto.ClientIdentity;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.presence.Heartbeat;
import tn.fss.ferforge.common.rmi.ScoreService;

/**
 * F5, F7 and F18: a session connects through JNDI, what the judge saves leaves through its delivery
 * loop, the heartbeat runs while the session is open, and nothing runs after it is closed.
 */
class JudgeSessionTest {

    @TempDir
    Path dir;

    private int registryPort;
    private Registry registry;
    private final FakeScoreService server = new FakeScoreService();
    private DatagramSocket presence;
    private Outbox outbox;

    @BeforeEach
    void setUp() throws Exception {
        try (ServerSocket free = new ServerSocket(0)) {
            registryPort = free.getLocalPort();
        }
        registry = LocateRegistry.createRegistry(registryPort);
        registry.rebind(ScoreService.JNDI_NAME, (ScoreService) UnicastRemoteObject.exportObject(server, 0));
        presence = new DatagramSocket(0, InetAddress.getLoopbackAddress());
        outbox = Outbox.open(dir.resolve("judge-outbox.json"));
    }

    @AfterEach
    void tearDown() throws Exception {
        presence.close();
        UnicastRemoteObject.unexportObject(server, true);
        UnicastRemoteObject.unexportObject(registry, true);
    }

    private JudgeSession open(ClientIdentity identity, Runnable afterDelivery) throws Exception {
        return JudgeSession.open("localhost", registryPort, presence.getLocalPort(), identity, outbox, afterDelivery);
    }

    @Test
    void anEvaluationSavedInTheOutboxIsReceivedThroughTheSession() throws Exception {
        CountDownLatch delivered = new CountDownLatch(2); // the pass at opening, then the one after the evaluation
        try (JudgeSession session = open(ClientIdentity.inMemory(), delivered::countDown)) {
            assertTrue(session.client.enroll("GOOD-CODE").accepted());
            outbox.add(session.client.sign("team-a", Map.of("idea", 20), Feedback.none()), System.currentTimeMillis());
            session.wake();
            assertTrue(delivered.await(10, TimeUnit.SECONDS));
            long giveUp = System.currentTimeMillis() + 5_000;
            while (!outbox.waiting().isEmpty() && System.currentTimeMillis() < giveUp) {
                Thread.sleep(20);
            }
            assertEquals(Outbox.State.RECEIVED, outbox.latest("R1", "team-a").orElseThrow().state());
            assertEquals("", session.delivery.problem());
        }
    }

    @Test
    void theHeartbeatRunsWhileTheSessionIsOpenAndStopsWithIt() throws Exception {
        ClientIdentity identity = ClientIdentity.inMemory();
        DatagramPacket packet = new DatagramPacket(new byte[Heartbeat.MAX_BYTES], Heartbeat.MAX_BYTES);
        JudgeSession session = open(identity, () -> { });
        assertTrue(session.client.enroll("GOOD-CODE").accepted());
        presence.setSoTimeout(5_000);
        presence.receive(packet); // the next beat after the enrollment, at most 2 s later
        Heartbeat beat = Heartbeat.parse(packet.getData(), packet.getLength());
        assertTrue(beat.verify(identity.publicKeyBase64()));
        session.close();
        presence.setSoTimeout(300);
        try {
            presence.receive(packet); // one sent just before the close may still be on its way
        } catch (SocketTimeoutException none) {
            // nothing was on its way
        }
        presence.setSoTimeout((int) HeartbeatSender.EVERY_MILLIS + 500);
        assertThrows(SocketTimeoutException.class, () -> presence.receive(packet), "no heartbeat after the close");
    }

    // ------------------------------------------------------------------ a closed session

    @Test
    void afterTheCloseNothingLeavesTheOutboxAndWakingDoesNoHarm() throws Exception {
        JudgeSession session = open(ClientIdentity.inMemory(), () -> { });
        assertTrue(session.client.enroll("GOOD-CODE").accepted());
        session.close();
        outbox.add(session.client.sign("team-a", Map.of("idea", 20), Feedback.none()), System.currentTimeMillis());
        session.wake(); // a click that reaches an old session after a reconnect
        Thread.sleep(1_000);
        assertEquals(Outbox.State.WAITING, outbox.latest("R1", "team-a").orElseThrow().state());
    }
}
