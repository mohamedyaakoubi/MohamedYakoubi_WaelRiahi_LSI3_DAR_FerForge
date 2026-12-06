package tn.fss.ferforge.common.record;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** F11 and threat model T49, T51: an anchor holds an event, a position and a fingerprint, nothing else. */
class AnchorTest {

    private static final String HEAD = "a".repeat(64);

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void anAnchorSurvivesItsMessageAndIsSmall() {
        Anchor anchor = new Anchor("s5-demo", 41, HEAD);
        byte[] message = anchor.toMessage();
        assertEquals("{\"event\":\"s5-demo\",\"head\":\"" + HEAD + "\",\"position\":41,\"type\":\"anchor\"}",
                new String(message, StandardCharsets.UTF_8));
        assertEquals(anchor, Anchor.parse(message));
        assertTrue(message.length <= Anchor.MAX_BYTES);
    }

    @Test
    void onlyAPlainEventAPositionAndAFingerprintAreAccepted() {
        assertThrows(IllegalArgumentException.class, () -> new Anchor("bad name", 1, HEAD));
        assertThrows(IllegalArgumentException.class, () -> new Anchor("e", -1, HEAD));
        assertThrows(IllegalArgumentException.class, () -> new Anchor("e", 1, "abc"));
        assertThrows(IllegalArgumentException.class, () -> new Anchor("e", 1, "G".repeat(64)));
        assertThrows(IllegalArgumentException.class, () -> new Anchor("e".repeat(41), 1, HEAD));
    }

    @Test
    void aMessageWithAnyOtherFieldOrShapeIsRefused() {
        String extra = "{\"event\":\"e\",\"head\":\"" + HEAD + "\",\"position\":1,\"score\":9,\"type\":\"anchor\"}";
        assertEquals("not an anchor", assertThrows(IllegalArgumentException.class, () -> Anchor.parse(bytes(extra))).getMessage());
        assertThrows(IllegalArgumentException.class, () -> Anchor.parse(bytes("{\"type\":\"score\"}")));
        assertThrows(IllegalArgumentException.class, () -> Anchor.parse(bytes("not json")));
        assertThrows(IllegalArgumentException.class, () -> Anchor.parse(bytes("{\"event\":\"e\",\"head\":\"" + HEAD
                + "\",\"position\":\"1\",\"type\":\"anchor\"}")));
        assertEquals("message too large", assertThrows(IllegalArgumentException.class,
                () -> Anchor.parse(new byte[Anchor.MAX_BYTES + 1])).getMessage());
    }
}
