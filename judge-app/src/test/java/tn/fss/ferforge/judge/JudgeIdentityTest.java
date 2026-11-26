package tn.fss.ferforge.judge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.Receipt;

/** F2 and F18: the judge's key stays on the laptop, survives a restart, and receipts are checked. */
class JudgeIdentityTest {

    @TempDir
    Path dir;

    @Test
    void theKeyIsCreatedOnceAndReloadedAfterARestart() throws Exception {
        Path file = dir.resolve("judge.properties");
        JudgeIdentity first = JudgeIdentity.loadOrCreate(file);
        JudgeIdentity again = JudgeIdentity.loadOrCreate(file);
        assertEquals(first.publicKeyBase64(), again.publicKeyBase64());
        assertTrue(Files.exists(file));
    }

    @Test
    void theJudgeIdIsRememberedAfterEnrollment() throws Exception {
        Path file = dir.resolve("judge.properties");
        JudgeIdentity identity = JudgeIdentity.loadOrCreate(file);
        assertFalse(identity.judgeId().isPresent());
        identity.rememberJudgeId("judge-1");
        assertEquals("judge-1", JudgeIdentity.loadOrCreate(file).judgeId().orElseThrow());
    }

    @Test
    void anInMemoryIdentityWritesNothingAndStillRemembersItsJudgeId() throws Exception {
        JudgeIdentity bot = JudgeIdentity.inMemory();
        bot.rememberJudgeId("judge-3");
        assertEquals("judge-3", bot.judgeId().orElseThrow());
        assertTrue(Ed25519Keys.verify(bot.publicKeyBase64(), new byte[] {1}, Ed25519Keys.sign(bot.privateKey(), new byte[] {1})));
        try (var listing = Files.list(dir)) {
            assertEquals(0, listing.count());
        }
    }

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
