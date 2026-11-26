package tn.fss.ferforge.server.core;

import static java.nio.charset.StandardCharsets.US_ASCII;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.PublicKey;
import tn.fss.ferforge.common.crypto.Ed25519Keys;

/**
 * The server's signing key for receipts (design F5). It is created at the first start in the data
 * folder and reused afterwards, so receipts stay checkable after a restart. The private key file is
 * created readable by its owner only wherever the file system has POSIX permissions (threat model
 * T16), and its content never appears in an error message.
 */
public final class ServerKeys {

    public static final String PRIVATE_FILE = "server-key.pk8";
    public static final String PUBLIC_FILE = "server-key.pub";

    private static final byte[] PROBE = "fer-forge server key check".getBytes(US_ASCII);

    private ServerKeys() {}

    public static KeyPair loadOrCreate(Path dir) throws IOException {
        Path privateFile = dir.resolve(PRIVATE_FILE);
        Path publicFile = dir.resolve(PUBLIC_FILE);
        if (Files.exists(privateFile)) {
            return load(privateFile, publicFile);
        }
        KeyPair keys = Ed25519Keys.generate();
        writeOwnerOnly(privateFile, Ed25519Keys.encodePrivate(keys.getPrivate()));
        Files.writeString(publicFile, Ed25519Keys.encodePublic(keys.getPublic()), US_ASCII);
        return keys;
    }

    private static KeyPair load(Path privateFile, Path publicFile) throws IOException {
        PrivateKey privateKey = Ed25519Keys.decodePrivate(Files.readString(privateFile, US_ASCII).trim());
        String publicText = Files.readString(publicFile, US_ASCII).trim();
        // a public file from another key would make every receipt fail to verify: refuse to start
        if (!Ed25519Keys.verify(publicText, PROBE, Ed25519Keys.sign(privateKey, PROBE))) {
            throw new IllegalStateException(PUBLIC_FILE + " does not belong to " + PRIVATE_FILE);
        }
        try {
            PublicKey publicKey = Ed25519Keys.decodePublic(publicText);
            return new KeyPair(publicKey, privateKey);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(PUBLIC_FILE + " is not a valid Ed25519 key", e);
        }
    }

    private static void writeOwnerOnly(Path file, String text) throws IOException {
        if (file.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            Files.createFile(file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
            Files.writeString(file, text, US_ASCII, StandardOpenOption.TRUNCATE_EXISTING);
        } else {
            Files.writeString(file, text, US_ASCII, StandardOpenOption.CREATE_NEW);
        }
    }
}
