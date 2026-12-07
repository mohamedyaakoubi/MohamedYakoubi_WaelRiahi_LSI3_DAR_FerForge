package tn.fss.ferforge.server.offsite;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Properties;
import java.util.regex.Pattern;

/**
 * Where the off-site copy goes (design N3, threat model T46): Neon's {@code postgresql://} address
 * turned into a JDBC address. TLS is always on and the server's certificate is always checked
 * ({@code sslmode=verify-full}), whatever the address asked for (ASVS v5.0.0-12.3.1, 12.3.2). The
 * password lives only in {@link #properties()}: never in the address, the text of this object or an
 * error message (13.3.2).
 */
public final class OffsiteConfig {

    private static final Pattern EVENT = Pattern.compile("[A-Za-z0-9-]{1,40}");

    private final String jdbcUrl;
    private final Properties properties;
    private final String event;
    private final byte[] key; // null: no key given, so the copy stays off

    private OffsiteConfig(String jdbcUrl, Properties properties, String event, byte[] key) {
        this.jdbcUrl = jdbcUrl;
        this.properties = properties;
        this.event = event;
        this.key = key;
    }

    /** The same settings with the encryption key (FERFORGE_OFFSITE_KEY, 32 bytes in Base64). */
    public OffsiteConfig withKey(String base64) {
        return new OffsiteConfig(jdbcUrl, properties, event, OffsiteCrypto.parseKey(base64));
    }

    /** Whether lines can be encrypted: without a key the server sends nothing (no plain copy). */
    public boolean hasKey() {
        return key != null;
    }

    /** The store, every line encrypted with the key before it leaves the server. */
    public OffsiteStore encryptedStore() {
        if (key == null) {
            throw new IllegalStateException("no FERFORGE_OFFSITE_KEY: the copy is not sent in plain text");
        }
        return new EncryptedOffsiteStore(new JdbcOffsiteStore(this), new OffsiteCrypto(key, event));
    }

    /** The same database for another event name (another space's rows). */
    public OffsiteConfig forEvent(String otherEvent) {
        if (otherEvent == null || !EVENT.matcher(otherEvent).matches()) {
            throw new IllegalArgumentException("the event name must be 1 to 40 letters, digits or dashes");
        }
        return new OffsiteConfig(jdbcUrl, properties, otherEvent, key);
    }

    /** {@code event} names this event's rows (the event folder), so several events can share one database. */
    public static OffsiteConfig parse(String postgresUrl, String event) {
        if (event == null || !EVENT.matcher(event).matches()) {
            throw new IllegalArgumentException("the event name must be 1 to 40 letters, digits or dashes");
        }
        URI uri;
        try {
            uri = URI.create(postgresUrl.trim());
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("the off-site address is not a postgresql:// address"); // no cause: it holds the text
        }
        String scheme = uri.getScheme();
        String userInfo = uri.getRawUserInfo();
        String path = uri.getPath();
        if (!("postgresql".equals(scheme) || "postgres".equals(scheme)) || uri.getHost() == null || userInfo == null
                || !userInfo.contains(":") || path == null || path.length() < 2) {
            throw new IllegalArgumentException("the off-site address must look like postgresql://user:password@host/database");
        }
        String user = URLDecoder.decode(userInfo.substring(0, userInfo.indexOf(':')), StandardCharsets.UTF_8);
        String password = URLDecoder.decode(userInfo.substring(userInfo.indexOf(':') + 1), StandardCharsets.UTF_8);
        int port = uri.getPort() > 0 ? uri.getPort() : 5432;
        Properties properties = new Properties();
        properties.setProperty("user", user);
        properties.setProperty("password", password);
        properties.setProperty("connectTimeout", "10");
        properties.setProperty("socketTimeout", "30");
        String jdbcUrl = "jdbc:postgresql://" + uri.getHost() + ":" + port + path
                + "?sslmode=verify-full&sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory";
        return new OffsiteConfig(jdbcUrl, properties, event, null);
    }

    public String jdbcUrl() {
        return jdbcUrl;
    }

    /** User, password and time limits, for the driver only. */
    public Properties properties() {
        Properties copy = new Properties();
        copy.putAll(properties);
        return copy;
    }

    public String event() {
        return event;
    }

    @Override
    public String toString() {
        return "off-site copy to " + jdbcUrl.substring(0, jdbcUrl.indexOf('?')) + " as " + properties.getProperty("user")
                + ", event " + event;
    }
}
