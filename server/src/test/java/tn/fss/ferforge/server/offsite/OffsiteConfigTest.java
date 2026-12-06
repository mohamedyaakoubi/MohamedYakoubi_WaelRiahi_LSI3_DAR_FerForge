package tn.fss.ferforge.server.offsite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/** Threat model T46, ASVS v5.0.0-12.3.1, 12.3.2 and 13.3.2: the copy always uses checked TLS and never shows its password. */
class OffsiteConfigTest {

    private static final String SECRET = "pw-" + "canary-" + "9f3k";

    @Test
    void aNeonAddressBecomesAJdbcAddressThatChecksTheCertificate() {
        OffsiteConfig c = OffsiteConfig.parse("postgresql://fer_owner:" + SECRET
                + "@ep-quiet-sky-123456.eu-central-1.aws.neon.tech/ferforge?sslmode=require&channel_binding=require", "s5-demo");
        assertEquals("jdbc:postgresql://ep-quiet-sky-123456.eu-central-1.aws.neon.tech:5432/ferforge"
                + "?sslmode=verify-full&sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory", c.jdbcUrl());
        assertEquals("fer_owner", c.properties().getProperty("user"));
        assertEquals(SECRET, c.properties().getProperty("password"));
        assertEquals("s5-demo", c.event());
    }

    @Test
    void anEncodedPasswordAndAPortAreRead() {
        OffsiteConfig c = OffsiteConfig.parse("postgres://u:p%40ss%2Fword@db.example.org:6543/x", "e1");
        assertEquals("p@ss/word", c.properties().getProperty("password"));
        assertEquals("jdbc:postgresql://db.example.org:6543/x?sslmode=verify-full&sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory",
                c.jdbcUrl());
    }

    @Test
    void thePasswordNeverAppearsInItsTextOrInAnError() {
        OffsiteConfig c = OffsiteConfig.parse("postgresql://u:" + SECRET + "@h.example.org/d", "e1");
        assertFalse(c.toString().contains(SECRET));
        assertEquals("off-site copy to jdbc:postgresql://h.example.org:5432/d as u, event e1", c.toString());
        assertFalse(c.jdbcUrl().contains(SECRET));
        for (String bad : new String[] {"mysql://u:" + SECRET + "@h/d", "postgresql://u:" + SECRET + "@h", "postgresql://h/d",
                "not a url " + SECRET}) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> OffsiteConfig.parse(bad, "e1"));
            assertFalse(e.getMessage().contains(SECRET), e.getMessage());
            assertFalse(String.valueOf(e.getCause()).contains(SECRET));
        }
    }

    @Test
    void theEventNameIsPlain() {
        assertThrows(IllegalArgumentException.class, () -> OffsiteConfig.parse("postgresql://u:p@h/d", "bad name; drop"));
        assertThrows(IllegalArgumentException.class, () -> OffsiteConfig.parse("postgresql://u:p@h/d", ""));
    }
}
