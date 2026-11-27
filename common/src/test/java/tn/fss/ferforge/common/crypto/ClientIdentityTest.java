package tn.fss.ferforge.common.crypto;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** F2 and threat model T16: a client's key stays on its machine, survives a restart, and stays private. */
class ClientIdentityTest {

    @TempDir
    Path dir;

    @Test
    void theKeyIsCreatedOnceAndReloadedAfterARestart() throws Exception {
        Path file = dir.resolve("judge.properties");
        ClientIdentity first = ClientIdentity.loadOrCreate(file);
        ClientIdentity again = ClientIdentity.loadOrCreate(file);
        assertEquals(first.publicKeyBase64(), again.publicKeyBase64());
        assertTrue(Files.exists(file));
    }

    @Test
    void theIdGivenByTheServerIsRemembered() throws Exception {
        Path file = dir.resolve("judge.properties");
        ClientIdentity identity = ClientIdentity.loadOrCreate(file);
        assertFalse(identity.id().isPresent());
        identity.rememberId("judge-1");
        assertEquals("judge-1", ClientIdentity.loadOrCreate(file).id().orElseThrow());
    }

    @Test
    void anInMemoryIdentityWritesNothingAndStillRemembersItsId() throws Exception {
        ClientIdentity bot = ClientIdentity.inMemory();
        bot.rememberId("judge-3");
        assertEquals("judge-3", bot.id().orElseThrow());
        assertTrue(Ed25519Keys.verify(bot.publicKeyBase64(), new byte[] {1}, Ed25519Keys.sign(bot.privateKey(), new byte[] {1})));
        try (var listing = Files.list(dir)) {
            assertEquals(0, listing.count());
        }
    }

    @Test
    void theKeyFileIsReadableByItsOwnerOnly() throws Exception {
        assumeTrue(dir.getFileSystem().supportedFileAttributeViews().contains("posix"),
                "POSIX permissions exist on Linux machines and in CI, not on Windows");
        Path file = dir.resolve("judge.properties");
        ClientIdentity.loadOrCreate(file).rememberId("judge-1");
        assertEquals(PosixFilePermissions.fromString("rw-------"), Files.getPosixFilePermissions(file));
    }
}
