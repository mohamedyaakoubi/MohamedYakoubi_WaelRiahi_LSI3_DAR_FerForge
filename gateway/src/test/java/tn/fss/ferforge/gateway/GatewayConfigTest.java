package tn.fss.ferforge.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class GatewayConfigTest {

    private static GatewayConfig with(String... pairs) {
        Map<String, String> env = new HashMap<>(Map.of("FERFORGE_ALLOWED_ORIGINS", "https://page.example"));
        for (int i = 0; i < pairs.length; i += 2) {
            env.put(pairs[i], pairs[i + 1]);
        }
        return GatewayConfig.fromEnvironment(env);
    }

    @Test
    void theDefaultsListenOnThisMachineOnly() {
        GatewayConfig c = with();
        assertEquals("127.0.0.1", c.bindHost());
        assertEquals(8080, c.port());
        assertEquals("localhost", c.serverHost());
        assertEquals(1099, c.registryPort());
        assertEquals(61616, c.brokerPort());
        assertEquals(Path.of("data/journal.jsonl"), c.record());
        assertEquals(Path.of("data/feedback.jsonl"), c.comments());
        assertTrue(c.cors().allowed("https://page.example"));
        assertEquals(Set.of(), c.trustedProxies());
        assertEquals(Optional.empty(), c.webDir());
        assertEquals(Optional.empty(), c.anchors());
    }

    @Test
    void everythingCanBeSet() {
        GatewayConfig c = with("FERFORGE_TRUSTED_PROXIES", " 10.0.0.1 , ::1 ", "FERFORGE_WEB_DIR", "web/dist", "FERFORGE_HEDERA_TOPIC",
                "0.0.12", "FERFORGE_ANCHOR_EVENT", "demo", "FERFORGE_GATEWAY_PORT", "65535", "FERFORGE_RMI_PORT", "0");
        assertEquals(Set.of("10.0.0.1", "::1"), c.trustedProxies());
        assertEquals(Optional.of(Path.of("web/dist")), c.webDir());
        assertEquals(Optional.of(new GatewayConfig.AnchorSource("0.0.12", "demo")), c.anchors());
        assertEquals(65_535, c.port());
        assertEquals(0, c.registryPort());
    }

    @Test
    void aWrongSettingStopsTheStart() {
        assertThrows(IllegalArgumentException.class, () -> GatewayConfig.fromEnvironment(Map.of()));
        for (String[] bad : new String[][] {{"FERFORGE_TRUSTED_PROXIES", "proxy"}, {"FERFORGE_HEDERA_TOPIC", "0.0.12"},
                {"FERFORGE_ANCHOR_EVENT", "demo"}, {"FERFORGE_HEDERA_TOPIC", "x", "FERFORGE_ANCHOR_EVENT", "demo"},
                {"FERFORGE_GATEWAY_PORT", "65536"}, {"FERFORGE_GATEWAY_PORT", "http"}}) {
            assertThrows(IllegalArgumentException.class, () -> with(bad), bad[0]);
        }
    }
}
