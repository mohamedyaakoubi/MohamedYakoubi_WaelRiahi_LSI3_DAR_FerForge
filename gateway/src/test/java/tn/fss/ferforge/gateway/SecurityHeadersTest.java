package tn.fss.ferforge.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.json.CanonicalJson;

/** The headers of every answer (threat model T68), and those of the hosted page. */
class SecurityHeadersTest {

    @Test
    void apiAnswersAreDataAndNeverKept() {
        Map<String, String> h = SecurityHeaders.api();
        assertEquals("default-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'", h.get("Content-Security-Policy"));
        assertEquals("no-store", h.get("Cache-Control"));
        common(h);
    }

    @Test
    void thePageRunsItsOwnScriptsOnly() {
        Map<String, String> h = SecurityHeaders.page();
        policy(h.get("Content-Security-Policy"));
        assertEquals("no-cache", h.get("Cache-Control"));
        common(h);
    }

    @Test
    @SuppressWarnings("unchecked")
    void theHostedPageHasTheSameProtection() throws Exception {
        Map<String, Object> vercel = CanonicalJson.read(Files.readString(Path.of("..", "web", "vercel.json")));
        Map<String, Object> rule = ((List<Map<String, Object>>) vercel.get("headers")).get(0);
        assertEquals("/(.*)", rule.get("source"));
        Map<String, String> h = new HashMap<>();
        for (Map<String, String> header : (List<Map<String, String>>) rule.get("headers")) {
            h.put(header.get("key"), header.get("value"));
        }
        policy(h.get("Content-Security-Policy"));
        common(h);
    }

    private static void policy(String csp) {
        for (String part : new String[] {"default-src 'none'", "script-src 'self'", "style-src 'self'", "object-src 'none'",
                "base-uri 'none'", "frame-ancestors 'none'", "connect-src 'self'"}) {
            assertTrue(csp.contains(part), part);
        }
        assertFalse(csp.contains("unsafe"), csp);
        assertFalse(csp.contains("*"), csp);
    }

    private static void common(Map<String, String> h) {
        assertEquals("max-age=31536000; includeSubDomains", h.get("Strict-Transport-Security"));
        assertEquals("nosniff", h.get("X-Content-Type-Options"));
        assertEquals("no-referrer", h.get("Referrer-Policy"));
    }
}
