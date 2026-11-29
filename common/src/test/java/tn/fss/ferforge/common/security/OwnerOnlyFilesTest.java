package tn.fss.ferforge.common.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Threat model T16 and T32, ASVS v5.0.0-2.3.3: owner-only files, replaced whole or not at all. */
class OwnerOnlyFilesTest {

    @TempDir
    Path dir;

    private static boolean posix(Path dir) {
        return dir.getFileSystem().supportedFileAttributeViews().contains("posix");
    }

    @Test
    void aNewFileAndItsFoldersAreCreatedForTheOwnerOnly() throws Exception {
        Path file = dir.resolve("a").resolve("b").resolve("keys.properties");
        OwnerOnlyFiles.create(file);
        assertTrue(Files.exists(file));
        assumeTrue(posix(dir), "POSIX permissions only");
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)));
    }

    @Test
    void creatingAnExistingFileKeepsItsContent() throws Exception {
        Path file = dir.resolve("keys.properties");
        Files.writeString(file, "kept", StandardCharsets.UTF_8);
        OwnerOnlyFiles.create(file);
        assertEquals("kept", Files.readString(file, StandardCharsets.UTF_8));
    }

    @Test
    void aWriteReplacesTheWholeContentAndLeavesNoTemporaryFile() throws Exception {
        Path file = dir.resolve("outbox.json");
        OwnerOnlyFiles.write(file, "a much longer first content".getBytes(StandardCharsets.UTF_8));
        OwnerOnlyFiles.write(file, "short".getBytes(StandardCharsets.UTF_8));
        assertEquals("short", Files.readString(file, StandardCharsets.UTF_8));
        assertFalse(Files.exists(dir.resolve("outbox.json.tmp")));
    }

    @Test
    void aTemporaryFileLeftByACrashIsReplacedNotAppended() throws Exception {
        Path file = dir.resolve("outbox.json");
        Files.writeString(dir.resolve("outbox.json.tmp"), "half of an old wr", StandardCharsets.UTF_8);
        OwnerOnlyFiles.write(file, "whole".getBytes(StandardCharsets.UTF_8));
        assertEquals("whole", Files.readString(file, StandardCharsets.UTF_8));
    }

    @Test
    void aWriteMakesEvenAPreviouslyOpenFileOwnerOnly() throws Exception {
        assumeTrue(posix(dir), "POSIX permissions only");
        Path file = dir.resolve("codes.csv");
        Files.writeString(file, "old", StandardCharsets.UTF_8);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
        OwnerOnlyFiles.write(file, "new".getBytes(StandardCharsets.UTF_8));
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)));
    }
}
