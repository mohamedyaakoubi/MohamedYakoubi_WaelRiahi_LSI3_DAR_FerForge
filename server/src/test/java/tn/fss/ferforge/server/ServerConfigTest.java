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

    @Test
    void thePresencePortListensOnUdp9876UnlessSetOtherwise() {
        ServerConfig defaults = ServerConfig.fromEnvironment(Map.of("FERFORGE_ORGANIZER_CODE", CODE));
        assertEquals("0.0.0.0:9876", defaults.presenceBind());
        assertEquals(9876, defaults.presenceAddress().getPort());
        ServerConfig set = ServerConfig.fromEnvironment(Map.of("FERFORGE_ORGANIZER_CODE", CODE, "FERFORGE_PRESENCE_BIND", "127.0.0.1:7000"));
        assertEquals(7000, set.presenceAddress().getPort());
        assertEquals("127.0.0.1", set.presenceAddress().getHostString());
    }

    @Test
    void aWrongPresenceAddressStopsTheStart() {
        for (String wrong : new String[] {"9876", ":9876", "0.0.0.0:"}) {
            assertEquals("FERFORGE_PRESENCE_BIND must look like 0.0.0.0:9876", assertThrows(IllegalArgumentException.class,
                    () -> ServerConfig.fromEnvironment(Map.of("FERFORGE_ORGANIZER_CODE", CODE, "FERFORGE_PRESENCE_BIND", wrong))).getMessage(), wrong);
        }
    }

    @Test
    void theOffSiteCopyIsOffUnlessAnAddressIsGivenAndItsEventIsTheDataFolder() {
        assertTrue(ServerConfig.fromEnvironment(Map.of("FERFORGE_ORGANIZER_CODE", CODE)).offsite().isEmpty());
        ServerConfig on = ServerConfig.fromEnvironment(Map.of("FERFORGE_ORGANIZER_CODE", CODE, "FERFORGE_DATA", "/data/s5-demo",
                "FERFORGE_OFFSITE_URL", "postgresql://u:pw-canary-77@h.example.org/d"));
        assertEquals("s5-demo", on.offsite().orElseThrow().event());
        ServerConfig named = ServerConfig.fromEnvironment(Map.of("FERFORGE_ORGANIZER_CODE", CODE,
                "FERFORGE_OFFSITE_URL", "postgresql://u:p@h.example.org/d", "FERFORGE_OFFSITE_EVENT", "other-event"));
        assertEquals("other-event", named.offsite().orElseThrow().event());
        assertFalse(on.toString().contains("pw-canary-77"), "the settings never print the password");
    }

    @Test
    void aWrongOffSiteAddressStopsTheStart() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> ServerConfig.fromEnvironment(Map.of(
                "FERFORGE_ORGANIZER_CODE", CODE, "FERFORGE_OFFSITE_URL", "http://u:pw-canary-77@h/d")));
        assertFalse(e.getMessage().contains("pw-canary-77"));
    }

    @Test
    void anchoringIsOnOnlyWithAllFourSettingsAndNeverPrintsItsKeys() {
        assertTrue(ServerConfig.fromEnvironment(Map.of("FERFORGE_ORGANIZER_CODE", CODE)).anchor().isEmpty());
        ServerConfig on = ServerConfig.fromEnvironment(Map.of("FERFORGE_ORGANIZER_CODE", CODE, "FERFORGE_DATA", "/data/s6-demo",
                "FERFORGE_HEDERA_OPERATOR_ID", "0.0.1234", "FERFORGE_HEDERA_OPERATOR_KEY", "op-key-canary-31",
                "FERFORGE_HEDERA_TOPIC", "0.0.5678", "FERFORGE_HEDERA_SUBMIT_KEY", "submit-key-canary-32"));
        assertEquals("0.0.5678", on.anchor().orElseThrow().topic());
        assertEquals("s6-demo", on.anchor().orElseThrow().event());
        assertFalse(on.toString().contains("op-key-canary-31") || on.toString().contains("submit-key-canary-32"));
        assertEquals("anchors on the testnet topic 0.0.5678 paid by 0.0.1234, event s6-demo", on.anchor().orElseThrow().toString());
    }

    @Test
    void someButNotAllAnchorSettingsStopTheStart() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> ServerConfig.fromEnvironment(Map.of(
                "FERFORGE_ORGANIZER_CODE", CODE, "FERFORGE_HEDERA_TOPIC", "0.0.5678")));
        assertTrue(e.getMessage().startsWith("anchoring needs all of"));
    }

    @Test
    void theFairnessBridgeIsOffUnlessItsAddressIsGiven() {
        assertTrue(ServerConfig.fromEnvironment(Map.of("FERFORGE_ORGANIZER_CODE", CODE)).bridge().isEmpty());
        assertTrue(ServerConfig.fromEnvironment(Map.of("FERFORGE_ORGANIZER_CODE", CODE, "FERFORGE_BRIDGE", " ")).bridge().isEmpty());
        var bridge = ServerConfig.fromEnvironment(Map.of("FERFORGE_ORGANIZER_CODE", CODE, "FERFORGE_BRIDGE", "bridge:7070")).bridge().orElseThrow();
        assertEquals("bridge", bridge.getHostString());
        assertEquals(7070, bridge.getPort());
        assertTrue(bridge.isUnresolved(), "the name is looked up at each call: a restarted container has a new address");
        assertEquals("FERFORGE_BRIDGE must look like bridge:7070", assertThrows(IllegalArgumentException.class,
                () -> ServerConfig.fromEnvironment(Map.of("FERFORGE_ORGANIZER_CODE", CODE, "FERFORGE_BRIDGE", "bridge"))).getMessage());
    }
}
