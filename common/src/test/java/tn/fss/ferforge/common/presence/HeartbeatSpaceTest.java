package tn.fss.ferforge.common.presence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.crypto.ClientIdentity;
import tn.fss.ferforge.common.crypto.Ed25519Keys;

/** A heartbeat names its space when it is not the main one, and the signature covers the space (T111). */
class HeartbeatSpaceTest {

    private final KeyPair judge = Ed25519Keys.generate();
    private final String key = Ed25519Keys.encodePublic(judge.getPublic());

    @Test
    void aSpaceHeartbeatTravelsWithItsSpaceAndVerifies() {
        byte[] packet = Heartbeat.sign(judge.getPrivate(), "dar", "rev-1", 7).toPacket();
        assertTrue(new String(packet, StandardCharsets.UTF_8).contains("\"space\":\"dar\""));
        Heartbeat read = Heartbeat.parse(packet, packet.length);
        assertEquals("dar", read.spaceId());
        assertEquals("rev-1", read.judgeId());
        assertTrue(read.verify(key));
    }

    @Test
    void theMainSpaceHasNoSpaceField() {
        byte[] packet = Heartbeat.sign(judge.getPrivate(), "main", "rev-1", 7).toPacket();
        assertFalse(new String(packet, StandardCharsets.UTF_8).contains("space"));
        assertEquals("main", Heartbeat.parse(packet, packet.length).spaceId());
    }

    @Test
    void theSignatureCoversTheSpace() {
        Heartbeat signed = Heartbeat.sign(judge.getPrivate(), "dar", "rev-1", 7);
        assertFalse(new Heartbeat("other", "rev-1", 7, signed.signature()).verify(key), "moved to another space");
        assertFalse(new Heartbeat("main", "rev-1", 7, signed.signature()).verify(key));
    }

    @Test
    void aMalformedSpaceIsRefused() {
        for (String space : new String[] {"\"main\"", "\"Bad Space\"", "7"}) {
            String json = "{\"judgeId\":\"rev-1\",\"seq\":1,\"signature\":\"" + "A".repeat(86) + "==\",\"space\":" + space
                    + ",\"type\":\"heartbeat\"}";
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            assertThrows(IllegalArgumentException.class, () -> Heartbeat.parse(bytes, bytes.length), space);
        }
    }

    @Test
    void anIdentityRemembersItsSpace() throws Exception {
        ClientIdentity identity = ClientIdentity.inMemory();
        assertEquals("main", identity.spaceId());
        identity.rememberSpace("dar");
        assertEquals("dar", identity.spaceId());
        identity.rememberSpace(null);
        assertEquals("main", identity.spaceId());
    }
}
