package tn.fss.ferforge.judge;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.Receipt;

/** F5 and F18: the judge's app trusts a receipt only if the server's signature matches it. */
class JudgeClientTest {

    @Test
    void aReceiptSignedByTheServerVerifiesAndAForgedOneDoesNot() {
        var server = Ed25519Keys.generate();
        byte[] signature = Ed25519Keys.sign(server.getPrivate(), Receipt.signedBytes("s-1", 4, "abcd"));
        Receipt good = new Receipt("s-1", true, "", 4, "abcd", 1, signature);
        Receipt movedPosition = new Receipt("s-1", true, "", 5, "abcd", 1, signature);
        String serverKey = Ed25519Keys.encodePublic(server.getPublic());
        assertTrue(JudgeClient.receiptIsGenuine(good, serverKey));
        assertFalse(JudgeClient.receiptIsGenuine(movedPosition, serverKey));
        assertFalse(JudgeClient.receiptIsGenuine(Receipt.rejected("s-1", "round closed"), serverKey));
    }
}
