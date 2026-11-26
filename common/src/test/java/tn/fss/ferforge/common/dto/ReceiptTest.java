package tn.fss.ferforge.common.dto;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** F5: what a receipt says, and the exact text the server signs. */
class ReceiptTest {

    @Test
    void aRefusalCarriesTheReasonAndNoRecord() {
        Receipt receipt = Receipt.rejected("s-1", "round closed");
        assertEquals("s-1", receipt.scoreId());
        assertFalse(receipt.accepted());
        assertEquals("round closed", receipt.reason());
        assertEquals(-1, receipt.position());
        assertEquals("", receipt.recordHash());
        assertEquals(0, receipt.serverReceivedMillis());
        assertEquals(0, receipt.serverSignature().length);
    }

    @Test
    void theSignedTextJoinsIdPositionAndFingerprint() {
        assertArrayEquals("s-1|7|ab12".getBytes(StandardCharsets.UTF_8), Receipt.signedBytes("s-1", 7, "ab12"));
    }
}
