package tn.fss.ferforge.common.security;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;

/**
 * Files only their owner may read: a key pair, the organizer's codes, a judge's outbox (threat
 * model T16, T32). Where the file system has POSIX permissions the file is created with mode 600;
 * on Windows it inherits the rights of its folder, which in a user's profile leaves other users
 * out. A write replaces the whole file in one rename after the new content is on disk, so a crash
 * leaves the old file or the new one, never half of one (ASVS v5.0.0-2.3.3).
 */
public final class OwnerOnlyFiles {

    private OwnerOnlyFiles() {}

    /** Creates the file and its folders if the file does not exist yet, readable by its owner only. */
    public static void create(Path file) throws IOException {
        Path target = file.toAbsolutePath();
        Files.createDirectories(target.getParent());
        if (Files.exists(target)) {
            return;
        }
        if (target.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            Files.createFile(target, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        } else {
            Files.createFile(target);
        }
    }

    /** Replaces the file's content: a new owner-only file next to it, flushed to disk, then one rename. */
    public static void write(Path file, byte[] content) throws IOException {
        Path target = file.toAbsolutePath();
        Path temp = target.resolveSibling(target.getFileName() + ".tmp");
        Files.deleteIfExists(temp); // left by a crash during an earlier write; the file itself is whole
        create(temp);
        try (FileChannel channel = FileChannel.open(temp, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
            ByteBuffer buffer = ByteBuffer.wrap(content);
            while (buffer.hasRemaining()) {
                channel.write(buffer);
            }
            channel.force(true);
        }
        Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }
}
