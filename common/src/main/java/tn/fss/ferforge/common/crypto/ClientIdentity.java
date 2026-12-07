package tn.fss.ferforge.common.crypto;

import java.io.IOException;
import java.io.Reader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.util.Optional;
import java.util.Properties;
import tn.fss.ferforge.common.security.OwnerOnlyFiles;

/**
 * A client's Ed25519 key pair and the id the server gave it (a judge id, or "organizer"), kept in
 * one local file (design F2). The private key never leaves the machine and is never shown. The
 * file is created readable by its owner only wherever the file system has POSIX permissions
 * (threat model T16). Bots use an identity that lives only in memory.
 */
public final class ClientIdentity {

    private final Path file;
    private final Properties properties;
    private final PrivateKey privateKey;
    private final String publicKeyBase64;

    private ClientIdentity(Path file, Properties properties, PrivateKey privateKey, String publicKeyBase64) {
        this.file = file;
        this.properties = properties;
        this.privateKey = privateKey;
        this.publicKeyBase64 = publicKeyBase64;
    }

    public static ClientIdentity loadOrCreate(Path file) throws IOException {
        Properties properties = new Properties();
        if (Files.exists(file)) {
            try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                properties.load(reader);
            }
            PrivateKey key = Ed25519Keys.decodePrivate(properties.getProperty("privateKey"));
            return new ClientIdentity(file, properties, key, properties.getProperty("publicKey"));
        }
        KeyPair keys = Ed25519Keys.generate();
        properties.setProperty("privateKey", Ed25519Keys.encodePrivate(keys.getPrivate()));
        properties.setProperty("publicKey", Ed25519Keys.encodePublic(keys.getPublic()));
        ClientIdentity identity = new ClientIdentity(file, properties, keys.getPrivate(), Ed25519Keys.encodePublic(keys.getPublic()));
        identity.save();
        return identity;
    }

    /** A key pair that lives only in memory, for bots: nothing is written to disk. */
    public static ClientIdentity inMemory() {
        KeyPair keys = Ed25519Keys.generate();
        return new ClientIdentity(null, new Properties(), keys.getPrivate(), Ed25519Keys.encodePublic(keys.getPublic()));
    }

    public void rememberId(String id) throws IOException {
        remember("id", id);
    }

    public Optional<String> id() {
        return value("id");
    }

    /** Keeps a small value next to the key, for example the organizer's last command number. */
    public void remember(String name, String value) throws IOException {
        if (name.equals("privateKey") || name.equals("publicKey")) {
            throw new IllegalArgumentException("the key itself cannot be replaced");
        }
        properties.setProperty(name, value);
        save();
    }

    public Optional<String> value(String name) {
        return Optional.ofNullable(properties.getProperty(name));
    }

    /** The space (tenant) this identity enrolled in; the main space until an enrollment names another. */
    public String spaceId() {
        return tn.fss.ferforge.common.space.SpaceIds.orMain(value("space").orElse(null));
    }

    public void rememberSpace(String spaceId) throws IOException {
        remember("space", tn.fss.ferforge.common.space.SpaceIds.orMain(spaceId));
    }

    public PrivateKey privateKey() {
        return privateKey;
    }

    public String publicKeyBase64() {
        return publicKeyBase64;
    }

    /** Replaces the file in one rename: a crash while saving never leaves a half-written key. */
    private void save() throws IOException {
        if (file == null) {
            return; // an in-memory identity
        }
        StringWriter text = new StringWriter();
        properties.store(text, "Fer forge identity: keep this file private");
        OwnerOnlyFiles.write(file, text.toString().getBytes(StandardCharsets.UTF_8));
    }
}
