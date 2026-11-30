package tn.fss.ferforge.server.presence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.channels.DatagramChannel;
import java.security.KeyPair;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.presence.Heartbeat;
import tn.fss.ferforge.messaging.PresenceEvent;
import tn.fss.ferforge.server.core.Clock;

/** F7, F17 and the S4 failure rows: the console receives the presence picture at a steady pace. */
class PresenceServiceTest {

    private final KeyPair rev1 = Ed25519Keys.generate();
    private final Map<String, String> keys = Map.of("rev-1", Ed25519Keys.encodePublic(rev1.getPublic()));

    private PresenceService start(BlockingQueue<PresenceEvent> published, Runnable onPublish) throws Exception {
        return PresenceService.start(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0),
                id -> Optional.ofNullable(keys.get(id)), () -> Set.of("rev-1", "rev-2"), Clock.SYSTEM, Duration.ofMillis(100),
                event -> {
                    onPublish.run();
                    published.add(event);
                });
    }

    @Test
    void aHeartbeatShowsUpInTheNextPublishedPicture() throws Exception {
        BlockingQueue<PresenceEvent> published = new LinkedBlockingQueue<>();
        try (PresenceService service = start(published, () -> { }); DatagramSocket laptop = new DatagramSocket()) {
            PresenceEvent first = published.poll(5, TimeUnit.SECONDS);
            assertEquals(List.of(new PresenceEvent.Judge("rev-1", false, -1), new PresenceEvent.Judge("rev-2", false, -1)),
                    first.judges(), "everyone enrolled is listed, even before a heartbeat");
            byte[] packet = Heartbeat.sign(rev1.getPrivate(), "rev-1", System.currentTimeMillis()).toPacket();
            laptop.send(new DatagramPacket(packet, packet.length, InetAddress.getLoopbackAddress(), service.port()));
            PresenceEvent seen = null;
            long giveUp = System.currentTimeMillis() + 5_000;
            while ((seen == null || !seen.judges().get(0).online()) && System.currentTimeMillis() < giveUp) {
                seen = published.poll(1, TimeUnit.SECONDS);
            }
            assertTrue(seen != null && seen.judges().get(0).online());
            assertEquals("rev-1", seen.judges().get(0).judgeId(), "online judges come first");
        }
    }

    @Test
    void aFailedPublishDoesNotStopThePictures() throws Exception {
        BlockingQueue<PresenceEvent> published = new LinkedBlockingQueue<>();
        int[] calls = {0};
        try (PresenceService service = start(published, () -> {
            if (calls[0]++ == 0) {
                throw new IllegalStateException("the broker is restarting");
            }
        })) {
            assertTrue(published.poll(5, TimeUnit.SECONDS) != null, "the picture after a failed one still goes out");
        }
    }

    @Test
    void thePictureCountsDroppedHeartbeats() throws Exception {
        try (PresenceService service = start(new LinkedBlockingQueue<>(), () -> { }); DatagramSocket laptop = new DatagramSocket()) {
            byte[] noise = "noise".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            laptop.send(new DatagramPacket(noise, noise.length, InetAddress.getLoopbackAddress(), service.port()));
            long giveUp = System.currentTimeMillis() + 5_000;
            while (service.picture().dropped().isEmpty() && System.currentTimeMillis() < giveUp) {
                Thread.sleep(20);
            }
            assertEquals(Map.of("not a heartbeat", 1L), service.picture().dropped());
        }
    }

    @Test
    void closingStopsThePicturesAndFreesThePort() throws Exception {
        BlockingQueue<PresenceEvent> published = new LinkedBlockingQueue<>();
        PresenceService service = start(published, () -> { });
        int port = service.port();
        assertTrue(published.poll(5, TimeUnit.SECONDS) != null);
        service.close();
        Thread.sleep(200); // a picture already on its way may still arrive
        published.clear();
        assertNull(published.poll(500, TimeUnit.MILLISECONDS), "no picture after the close");
        try (DatagramChannel again = DatagramChannel.open().bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), port))) {
            assertEquals(port, ((InetSocketAddress) again.getLocalAddress()).getPort());
        }
    }

    @Test
    void thePublishingThreadNeverKeepsTheServerFromStopping() throws Exception {
        BlockingQueue<PresenceEvent> published = new LinkedBlockingQueue<>();
        try (PresenceService service = start(published, () -> { })) {
            assertTrue(published.poll(5, TimeUnit.SECONDS) != null); // the thread exists once a picture went out
            List<Thread> threads = Thread.getAllStackTraces().keySet().stream()
                    .filter(t -> t.getName().equals("presence-publisher") && t.isAlive()).toList();
            assertFalse(threads.isEmpty());
            assertTrue(threads.stream().allMatch(Thread::isDaemon));
        }
    }
}
