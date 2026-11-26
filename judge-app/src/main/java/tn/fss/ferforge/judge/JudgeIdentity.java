package tn.fss.ferforge.judge;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.util.Optional;
import java.util.Properties;
import tn.fss.ferforge.common.crypto.Ed25519Keys;

/**
 * The judge's key pair and judge id, kept in one local file (design F2). The private key never
 * leaves the laptop and is never shown in the window or a log.
 */
public final class JudgeIdentity {

    private final Path file;
    private final Properties properties;
    private final PrivateKey privateKey;
    private final String publicKeyBase64;

    private JudgeIdentity(Path file, Properties properties, PrivateKey privateKey, String publicKeyBase64) {
        this.file = file;
        this.properties = properties;
        this.privateKey = privateKey;
        this.publicKeyBase64 = publicKeyBase64;
    }

    public static JudgeIdentity loadOrCreate(Path file) throws IOException {
        Properties properties = new Properties();
        if (Files.exists(file)) {
            try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                properties.load(reader);
            }
            PrivateKey key = Ed25519Keys.decodePrivate(properties.getProperty("privateKey"));
            return new JudgeIdentity(file, properties, key, properties.getProperty("publicKey"));
        }
        KeyPair keys = Ed25519Keys.generate();
        properties.setProperty("privateKey", Ed25519Keys.encodePrivate(keys.getPrivate()));
        properties.setProperty("publicKey", Ed25519Keys.encodePublic(keys.getPublic()));
        JudgeIdentity identity = new JudgeIdentity(file, properties, keys.getPrivate(),
                Ed25519Keys.encodePublic(keys.getPublic()));
        identity.save();
        return identity;
    }

    /** A key pair that lives only in memory, for judge bots: nothing is written to disk. */
    public static JudgeIdentity inMemory() {
        KeyPair keys = Ed25519Keys.generate();
        return new JudgeIdentity(null, new Properties(), keys.getPrivate(), Ed25519Keys.encodePublic(keys.getPublic()));
    }

    public void rememberJudgeId(String judgeId) throws IOException {
        properties.setProperty("judgeId", judgeId);
        save();
    }

    public Optional<String> judgeId() {
        return Optional.ofNullable(properties.getProperty("judgeId"));
    }

    public PrivateKey privateKey() {
        return privateKey;
    }

    public String publicKeyBase64() {
        return publicKeyBase64;
    }

    private void save() throws IOException {
        if (file == null) {
            return; // an in-memory identity
        }
        Files.createDirectories(file.toAbsolutePath().getParent());
        try (Writer writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            properties.store(writer, "Fer forge judge identity: keep this file private");
        }
        file.toFile().setReadable(false, false);
        file.toFile().setReadable(true, true);
    }
}
