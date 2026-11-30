package tn.fss.ferforge.common.presence;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.crypto.Ed25519Keys;

/** F7 and threat model T38 to T40: a heartbeat is small, signed, and nothing else gets through. */
class HeartbeatTest {

    private final KeyPair judge = Ed25519Keys.generate();
    private final String key = Ed25519Keys.encodePublic(judge.getPublic());

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void aHeartbeatSurvivesItsPacketAndVerifiesWithTheJudgesKey() {
        Heartbeat sent = Heartbeat.sign(judge.getPrivate(), "rev-1", 1_765_000_000_123L);
        byte[] packet = sent.toPacket();
        assertTrue(packet.length <= Heartbeat.MAX_BYTES, "fits in one small packet: " + packet.length);
        Heartbeat back = Heartbeat.parse(packet, packet.length);
        assertEquals("rev-1", back.judgeId());
        assertEquals(1_765_000_000_123L, back.seq());
        assertArrayEquals(sent.signature(), back.signature());
        assertTrue(back.verify(key));
    }

    @Test
    void anotherIdAnotherNumberOrAnotherKeyDoesNotVerify() {
        Heartbeat sent = Heartbeat.sign(judge.getPrivate(), "rev-1", 5);
        assertFalse(new Heartbeat("rev-2", 5, sent.signature()).verify(key));
        assertFalse(new Heartbeat("rev-1", 6, sent.signature()).verify(key));
        assertFalse(sent.verify(Ed25519Keys.encodePublic(Ed25519Keys.generate().getPublic())));
    }

    @Test
    void theLaptopsClockIsNotPartOfIt() {
        String text = new String(Heartbeat.sign(judge.getPrivate(), "rev-1", 5).toPacket(), StandardCharsets.UTF_8);
        assertEquals("{\"judgeId\":\"rev-1\",\"seq\":5,\"signature\":", text.substring(0, text.indexOf(":\"", 30) + 1));
        assertFalse(text.contains("time") || text.contains("millis"));
    }

    @Test
    void anythingThatIsNotAHeartbeatIsRefused() {
        String sig = "\"" + "A".repeat(86) + "==\"";
        assertThrows(IllegalArgumentException.class, () -> Heartbeat.parse(bytes("not json"), 8));
        assertThrows(IllegalArgumentException.class, () -> Heartbeat.parse(bytes("{\"type\":\"score\"}"), 16));
        String noId = "{\"type\":\"heartbeat\",\"seq\":1,\"signature\":" + sig + "}";
        assertThrows(IllegalArgumentException.class, () -> Heartbeat.parse(bytes(noId), noId.length()));
        String longId = "{\"type\":\"heartbeat\",\"judgeId\":\"" + "j".repeat(65) + "\",\"seq\":1,\"signature\":" + sig + "}";
        assertThrows(IllegalArgumentException.class, () -> Heartbeat.parse(bytes(longId), longId.length()));
        String shortSig = "{\"type\":\"heartbeat\",\"judgeId\":\"rev-1\",\"seq\":1,\"signature\":\"AAAA\"}";
        assertEquals("a signature has 64 bytes",
                assertThrows(IllegalArgumentException.class, () -> Heartbeat.parse(bytes(shortSig), shortSig.length())).getMessage());
        String noSeq = "{\"type\":\"heartbeat\",\"judgeId\":\"rev-1\",\"signature\":" + sig + "}";
        assertThrows(IllegalArgumentException.class, () -> Heartbeat.parse(bytes(noSeq), noSeq.length()));
    }

    @Test
    void aPacketOverTheLimitIsRefusedBeforeItIsRead() {
        byte[] big = new byte[Heartbeat.MAX_BYTES + 1];
        assertEquals("packet too large",
                assertThrows(IllegalArgumentException.class, () -> Heartbeat.parse(big, big.length)).getMessage());
        String ok = "{\"type\":\"heartbeat\",\"judgeId\":\"" + "j".repeat(64) + "\",\"seq\":1,\"signature\":\"" + "A".repeat(86) + "==\"}";
        assertEquals(64, Heartbeat.parse(bytes(ok), ok.length()).judgeId().length(), "64 characters is the longest id");
    }

    @Test
    void exactlyTheLimitIsReadAndOneByteMoreIsNot() {
        String head = "{\"judgeId\":\"rev-1\",\"pad\":\"";
        String tail = "\",\"seq\":1,\"signature\":\"" + "A".repeat(86) + "==\",\"type\":\"heartbeat\"}";
        byte[] limit = bytes(head + "x".repeat(Heartbeat.MAX_BYTES - head.length() - tail.length()) + tail);
        assertEquals(Heartbeat.MAX_BYTES, limit.length);
        assertEquals("rev-1", Heartbeat.parse(limit, limit.length).judgeId());
        byte[] over = bytes(head + "x".repeat(Heartbeat.MAX_BYTES + 1 - head.length() - tail.length()) + tail);
        assertEquals("packet too large",
                assertThrows(IllegalArgumentException.class, () -> Heartbeat.parse(over, over.length)).getMessage());
    }
}
