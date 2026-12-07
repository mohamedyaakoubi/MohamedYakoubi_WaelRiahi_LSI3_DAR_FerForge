package tn.fss.ferforge.server.presence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.channels.DatagramChannel;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.presence.Heartbeat;
import tn.fss.ferforge.server.core.Clock;

/** F7, threat model T38 to T40, ASVS v5.0.0-2.4.1 and 15.2.2: what the presence port lets through, cheapest checks first. */
class PresenceListenerTest {

    private static final long SECOND = 1_000_000_000L;
    private final KeyPair rev1 = Ed25519Keys.generate();
    private final Map<String, String> keys = Map.of("rev-1", Ed25519Keys.encodePublic(rev1.getPublic()));
    private final Presence presence = new Presence();
    private final InetAddress laptop = InetAddress.getLoopbackAddress();

    private PresenceListener listener() throws Exception {
        return PresenceListener.start(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), presence,
                who -> Optional.ofNullable(keys.get(who.substring(who.indexOf('/') + 1))), Clock.SYSTEM);
    }

    private static void handle(PresenceListener listener, byte[] packet, InetAddress from, long now) {
        listener.handle(packet, packet.length, from, now);
    }

    private byte[] beat(String judgeId, long seq) {
        return Heartbeat.sign(rev1.getPrivate(), judgeId, seq).toPacket();
    }

    private boolean online(String judgeId, long now) {
        return presence.snapshot(List.of(PresenceListener.who("main", judgeId)), now).get(0).online();
    }

    /** A heartbeat of rev-1, correctly signed, padded with an extra field to exactly {@code size} bytes. */
    private byte[] paddedBeat(long seq, int size) {
        String signature = Base64.getEncoder().encodeToString(Ed25519Keys.sign(rev1.getPrivate(), Heartbeat.signedBytes("rev-1", seq)));
        String head = "{\"judgeId\":\"rev-1\",\"pad\":\"";
        String tail = "\",\"seq\":" + seq + ",\"signature\":\"" + signature + "\",\"type\":\"heartbeat\"}";
        byte[] packet = (head + "x".repeat(size - head.length() - tail.length()) + tail).getBytes(StandardCharsets.UTF_8);
        assertEquals(size, packet.length);
        return packet;
    }

    private static InetAddress address(int i) throws Exception {
        return InetAddress.getByAddress(new byte[] {100, (byte) (64 + (i >> 16)), (byte) (i >> 8), (byte) i});
    }

    private static List<Thread> threadsNamed(String name) {
        return Thread.getAllStackTraces().keySet().stream().filter(t -> t.getName().equals(name) && t.isAlive()).toList();
    }

    @Test
    void aSignedHeartbeatFromAnEnrolledJudgeCounts() throws Exception {
        try (PresenceListener listener = listener()) {
            handle(listener, beat("rev-1", 1), laptop, 10 * SECOND);
            assertTrue(online("rev-1", 10 * SECOND));
            assertEquals(Map.of(), presence.dropped());
        }
    }

    @Test
    void eachKindOfBadPacketIsDroppedAndCounted() throws Exception {
        try (PresenceListener listener = listener()) {
            handle(listener, new byte[Heartbeat.MAX_BYTES + 1], laptop, SECOND);
            handle(listener, "hello".getBytes(java.nio.charset.StandardCharsets.UTF_8), InetAddress.getByName("100.64.0.2"), SECOND);
            handle(listener, beat("intruder", 1), InetAddress.getByName("100.64.0.3"), SECOND); // signed, but not enrolled
            byte[] forged = new Heartbeat("rev-1", 7, new byte[64]).toPacket();
            handle(listener, forged, InetAddress.getByName("100.64.0.4"), SECOND);
            assertEquals(Map.of("too large", 1L, "not a heartbeat", 1L, "unknown judge", 1L, "bad signature", 1L), presence.dropped());
            assertEquals(false, online("rev-1", SECOND));
        }
    }

    @Test
    void theCheapChecksComeBeforeTheSignature() throws Exception {
        try (PresenceListener listener = listener()) {
            handle(listener, new Heartbeat("intruder", 1, new byte[64]).toPacket(), laptop, SECOND); // bad signature too
            handle(listener, beat("rev-1", 10), laptop, SECOND);
            handle(listener, new Heartbeat("rev-1", 5, new byte[64]).toPacket(), laptop, SECOND); // old number and bad signature
            assertEquals(Map.of("unknown judge", 1L, "old or repeated sequence number", 1L), presence.dropped(),
                    "no signature was checked for these two");
        }
    }

    @Test
    void anAddressMaySendFivePacketsASecond() throws Exception {
        try (PresenceListener listener = listener()) {
            for (long seq = 1; seq <= PresenceListener.MAX_PER_SECOND; seq++) {
                handle(listener, beat("rev-1", seq), laptop, 10 * SECOND);
            }
            handle(listener, beat("rev-1", 6), laptop, 10 * SECOND + SECOND - 1);
            assertEquals(Map.of("too many from one address", 1L), presence.dropped());
            handle(listener, beat("intruder", 1), InetAddress.getByName("100.64.0.9"), 10 * SECOND + SECOND - 1);
            assertEquals(1L, presence.dropped().get("unknown judge"), "another address has its own count");
            handle(listener, beat("rev-1", 7), laptop, 11 * SECOND);
            assertEquals(Map.of("too many from one address", 1L, "unknown judge", 1L), presence.dropped(), "a new second, a new count");
        }
    }

    @Test
    void aHeartbeatOfExactlyTheLimitPassesAndOneByteMoreIsTooLarge() throws Exception {
        try (PresenceListener listener = listener()) {
            handle(listener, paddedBeat(1, Heartbeat.MAX_BYTES), laptop, SECOND);
            assertTrue(online("rev-1", SECOND), "512 bytes is allowed");
            handle(listener, paddedBeat(2, Heartbeat.MAX_BYTES + 1), laptop, 3 * SECOND);
            assertEquals(Map.of("too large", 1L), presence.dropped());
        }
    }

    @Test
    void whenTheRateTableIsFullOnlyCountsOlderThanASecondAreForgotten() throws Exception {
        byte[] junk = {'x'};
        int full = PresenceListener.MAX_TRACKED_ADDRESSES;
        try (PresenceListener listener = listener()) {
            for (int i = 0; i < full - 1; i++) {
                handle(listener, junk, address(i), 0);
            }
            handle(listener, junk, address(70_000), SECOND / 2); // still within its second at the end
            assertEquals(full, listener.trackedAddresses());
            handle(listener, junk, address(0), SECOND / 2 + 1); // a known address frees nothing
            assertEquals(full, listener.trackedAddresses());
            handle(listener, junk, address(80_000), SECOND); // exactly one second after the first ones
            assertEquals(2, listener.trackedAddresses(), "the stale ones went; the recent one and the newcomer stay");
        }
    }

    @Test
    void whenTheRateTableIsFullOfRecentCountsItStartsAgain() throws Exception {
        byte[] junk = {'x'};
        int full = PresenceListener.MAX_TRACKED_ADDRESSES;
        try (PresenceListener listener = listener()) {
            for (int i = 0; i < full; i++) {
                handle(listener, junk, address(i), 0);
            }
            handle(listener, junk, address(80_000), SECOND - 1); // nothing is a second old yet
            assertEquals(1, listener.trackedAddresses(), "bounded memory wins over the counts");
        }
    }

    @Test
    void closingFreesThePort() throws Exception {
        PresenceListener listener = listener();
        int port = listener.port();
        listener.close();
        try (DatagramChannel again = DatagramChannel.open().bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), port))) {
            assertEquals(port, ((InetSocketAddress) again.getLocalAddress()).getPort());
        }
    }

    @Test
    void thePortIsFreeAsSoonAsCloseReturnsEveryTime() throws Exception {
        int port = 0;
        for (int i = 0; i < 200; i++) { // the late close showed up only now and then (seen once in CI)
            PresenceListener listener = PresenceListener.start(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), presence,
                    who -> Optional.ofNullable(keys.get(who.substring(who.indexOf('/') + 1))), Clock.SYSTEM);
            port = listener.port();
            listener.close();
            assertTrue(threadsNamed("presence-listener").isEmpty(), "the listening thread has ended, round " + i);
        }
    }

    @Test
    void theListeningThreadNeverKeepsTheServerFromStopping() throws Exception {
        try (PresenceListener listener = listener()) {
            List<Thread> threads = threadsNamed("presence-listener");
            assertFalse(threads.isEmpty());
            assertTrue(threads.stream().allMatch(Thread::isDaemon));
        }
    }

    @Test
    void aFailureWhileHandlingAPacketIsCountedAndTheListenerGoesOn() throws Exception {
        try (PresenceListener listener = PresenceListener.start(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), presence,
                id -> {
                    throw new IllegalStateException("the judges' keys cannot be read");
                }, Clock.SYSTEM);
             DatagramSocket laptopSocket = new DatagramSocket()) {
            byte[] packet = beat("rev-1", 1);
            laptopSocket.send(new DatagramPacket(packet, packet.length, InetAddress.getLoopbackAddress(), listener.port()));
            byte[] junk = "hello".getBytes(StandardCharsets.UTF_8);
            laptopSocket.send(new DatagramPacket(junk, junk.length, InetAddress.getLoopbackAddress(), listener.port()));
            long giveUp = System.currentTimeMillis() + 5_000;
            while (presence.dropped().size() < 2 && System.currentTimeMillis() < giveUp) {
                Thread.sleep(20);
            }
            assertEquals(Map.of("could not be read", 1L, "not a heartbeat", 1L), presence.dropped());
        }
    }

    @Test
    void aRealHeartbeatArrivesOverUdp() throws Exception {
        try (PresenceListener listener = listener(); DatagramSocket laptopSocket = new DatagramSocket()) {
            byte[] packet = beat("rev-1", System.currentTimeMillis());
            laptopSocket.send(new DatagramPacket(packet, packet.length, InetAddress.getLoopbackAddress(), listener.port()));
            byte[] big = new byte[2_000];
            laptopSocket.send(new DatagramPacket(big, big.length, InetAddress.getLoopbackAddress(), listener.port()));
            long giveUp = System.currentTimeMillis() + 5_000;
            while ((!online("rev-1", System.nanoTime()) || presence.dropped().isEmpty()) && System.currentTimeMillis() < giveUp) {
                Thread.sleep(20);
            }
            assertTrue(online("rev-1", System.nanoTime()));
            assertEquals(Map.of("too large", 1L), presence.dropped(), "a long datagram is cut at 513 bytes, then dropped");
        }
    }
}
