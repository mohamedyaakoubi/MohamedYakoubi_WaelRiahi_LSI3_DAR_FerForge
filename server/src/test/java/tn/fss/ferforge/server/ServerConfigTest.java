package tn.fss.ferforge.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.server.core.Codes;

/** The same image runs on a laptop and on the cloud machine: settings come from the environment. */
class ServerConfigTest {

    private static final String CODE = "ABCD-EFGH-JKMN-PQRS-TVWX-YZ23";

    @Test
    void theOrganizerCodeIsRequiredLongAndNeverQuoted() {
        var missing = assertThrows(IllegalArgumentException.class, () -> ServerConfig.fromEnvironment(Map.of()));
        assertTrue(missing.getMessage().contains("FERFORGE_ORGANIZER_CODE"));
        var shortCode = assertThrows(IllegalArgumentException.class,
                () -> ServerConfig.fromEnvironment(Map.of("FERFORGE_ORGANIZER_CODE", "SECRET-SHORT")));
        assertFalse(shortCode.getMessage().contains("SECRET"));
    }

    @Test
    void defaultsApplyAndOnlyTheCodesFingerprintIsKept() {
        ServerConfig config = ServerConfig.fromEnvironment(Map.of("FERFORGE_ORGANIZER_CODE", CODE));
        assertEquals(Path.of("data"), config.dataDir());
        assertEquals(1099, config.registryPort());
        assertEquals(1100, config.objectPort());
        assertEquals("tcp://0.0.0.0:61616", config.brokerBind());
        assertEquals(Codes.hash(CODE), config.organizerCodeHash());
        assertFalse(config.toString().contains("ABCD"));
    }

    @Test
    void environmentValuesAreRead() {
        ServerConfig config = ServerConfig.fromEnvironment(Map.of("FERFORGE_ORGANIZER_CODE", CODE,
                "FERFORGE_DATA", "/data", "FERFORGE_RMI_PORT", "2099", "FERFORGE_OBJECT_PORT", "2100",
                "FERFORGE_BROKER_BIND", "tcp://127.0.0.1:0"));
        assertEquals(Path.of("/data"), config.dataDir());
        assertEquals(2099, config.registryPort());
        assertEquals(2100, config.objectPort());
        assertEquals("tcp://127.0.0.1:0", config.brokerBind());
    }
}
