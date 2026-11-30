package tn.fss.ferforge.judge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.crypto.ClientIdentity;
import tn.fss.ferforge.common.presence.Heartbeat;

/** F7 and threat model T38, T39: the judge's app announces itself with signed, growing heartbeats. */
class HeartbeatSenderTest {

    private DatagramSocket server;
    private final ClientIdentity identity = ClientIdentity.inMemory();
    private final AtomicLong clock = new AtomicLong(1_765_000_000_000L);

    @BeforeEach
    void setUp() throws Exception {
        server = new DatagramSocket(0, InetAddress.getLoopbackAddress());
        server.setSoTimeout(3_000);
    }

    @AfterEach
    void tearDown() {
        server.close();
    }

    private HeartbeatSender sender() throws Exception {
        return new HeartbeatSender(new InetSocketAddress(InetAddress.getLoopbackAddress(), server.getLocalPort()), identity, clock::get);
    }

    private Heartbeat receive() throws Exception {
        DatagramPacket packet = new DatagramPacket(new byte[Heartbeat.MAX_BYTES + 1], Heartbeat.MAX_BYTES + 1);
        server.receive(packet);
        return Heartbeat.parse(packet.getData(), packet.getLength());
    }

    @Test
    void nothingIsSentBeforeTheJudgeEnrolls() throws Exception {
        try (HeartbeatSender sender = sender()) {
            assertFalse(sender.beat());
            server.setSoTimeout(300);
            boolean received;
            try {
                receive();
                received = true;
            } catch (SocketTimeoutException expected) {
                received = false;
            }
            assertFalse(received);
        }
    }

    @Test
    void eachHeartbeatIsSignedByTheJudgeAndNumberedAboveTheLastOne() throws Exception {
        identity.rememberId("rev-1");
        try (HeartbeatSender sender = sender()) {
            assertTrue(sender.beat());
            assertTrue(sender.beat()); // same clock reading: the number still grows
            clock.addAndGet(-60_000); // the laptop's clock is set back a minute
            assertTrue(sender.beat());
            Heartbeat first = receive();
            Heartbeat second = receive();
            Heartbeat third = receive();
            assertEquals("rev-1", first.judgeId());
            assertEquals(1_765_000_000_000L, first.seq());
            assertEquals(first.seq() + 1, second.seq());
            assertEquals(second.seq() + 1, third.seq());
            assertTrue(first.verify(identity.publicKeyBase64()) && third.verify(identity.publicKeyBase64()));
        }
    }

    @Test
    void onceStartedItBeatsOnItsOwn() throws Exception {
        identity.rememberId("rev-1");
        try (HeartbeatSender sender = sender()) {
            sender.start();
            assertEquals("rev-1", receive().judgeId(), "the first heartbeat goes at once");
            List<Thread> threads = Thread.getAllStackTraces().keySet().stream()
                    .filter(t -> t.getName().equals("judge-heartbeat") && t.isAlive()).toList();
            assertFalse(threads.isEmpty());
            assertTrue(threads.stream().allMatch(Thread::isDaemon), "the heartbeat never keeps the app from closing");
        }
    }

    @Test
    void afterTheCloseNothingIsSent() throws Exception {
        identity.rememberId("rev-1");
        HeartbeatSender sender = sender();
        assertTrue(sender.beat());
        sender.close();
        assertFalse(sender.beat(), "the socket is closed");
    }
}
