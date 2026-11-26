package tn.fss.ferforge.server.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.KeyPair;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.crypto.Ed25519Keys;

/** F5 and threat model T16: the receipt key survives restarts and stays private. */
class ServerKeysTest {

    @TempDir
    Path dir;

    @Test
    void theKeyIsCreatedOnceAndReusedAfterARestart() throws Exception {
        KeyPair first = ServerKeys.loadOrCreate(dir);
        assertTrue(Files.exists(dir.resolve(ServerKeys.PRIVATE_FILE)));
        assertTrue(Files.exists(dir.resolve(ServerKeys.PUBLIC_FILE)));
        KeyPair again = ServerKeys.loadOrCreate(dir);
        assertArrayEquals(first.getPublic().getEncoded(), again.getPublic().getEncoded());
        assertArrayEquals(first.getPrivate().getEncoded(), again.getPrivate().getEncoded());
    }

    @Test
    void aPublicFileFromAnotherKeyStopsTheStart() throws Exception {
        ServerKeys.loadOrCreate(dir);
        Files.writeString(dir.resolve(ServerKeys.PUBLIC_FILE), Ed25519Keys.encodePublic(Ed25519Keys.generate().getPublic()));
        var error = assertThrows(IllegalStateException.class, () -> ServerKeys.loadOrCreate(dir));
        assertEquals("server-key.pub does not belong to server-key.pk8", error.getMessage());
    }

    @Test
    void aDamagedPrivateFileStopsTheStartWithoutShowingItsContent() throws Exception {
        ServerKeys.loadOrCreate(dir);
        Files.writeString(dir.resolve(ServerKeys.PRIVATE_FILE), "QUJDREVG-damaged");
        var error = assertThrows(IllegalArgumentException.class, () -> ServerKeys.loadOrCreate(dir));
        assertFalse(error.getMessage().contains("QUJDREVG"));
    }

    @Test
    void thePrivateFileIsReadableByItsOwnerOnly() throws Exception {
        assumeTrue(dir.getFileSystem().supportedFileAttributeViews().contains("posix"),
                "POSIX permissions exist on the Linux server and in CI, not on Windows");
        ServerKeys.loadOrCreate(dir);
        assertEquals(PosixFilePermissions.fromString("rw-------"),
                Files.getPosixFilePermissions(dir.resolve(ServerKeys.PRIVATE_FILE)));
    }
}
