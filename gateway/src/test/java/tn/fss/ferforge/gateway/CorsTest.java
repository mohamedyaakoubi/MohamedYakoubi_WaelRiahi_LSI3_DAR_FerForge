package tn.fss.ferforge.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** Which pages may use the gateway (threat model T66). */
class CorsTest {

    private final Cors cors = Cors.parse(" https://page.example , http://localhost:5173,http://127.0.0.1:8080 ");

    @Test
    void onlyListedOriginsAreAllowed() {
        assertTrue(cors.allowed("https://page.example"));
        assertTrue(cors.allowed("http://localhost:5173"));
        assertTrue(cors.allowed("http://127.0.0.1:8080"));
        for (String bad : new String[] {null, "null", "", "https://page.example.evil.example", "http://page.example",
                "https://page.example:444", "https://sub.page.example"}) {
            assertFalse(cors.allowed(bad), String.valueOf(bad));
        }
    }

    @Test
    void theAnswerNamesAnAllowedOriginOnly() {
        assertEquals(Map.of("Access-Control-Allow-Origin", "https://page.example", "Vary", "Origin"), cors.headers("https://page.example"));
        assertEquals(Map.of("Vary", "Origin"), cors.headers("https://evil.example"));
    }

    @Test
    void aPreflightIsAnsweredForListedOriginsAndServedMethods() {
        for (String method : new String[] {"GET", "POST"}) {
            assertEquals(Map.of("Access-Control-Allow-Origin", "https://page.example", "Vary", "Origin",
                    "Access-Control-Allow-Methods", "GET, POST, OPTIONS", "Access-Control-Allow-Headers", "Content-Type",
                    "Access-Control-Max-Age", "600"), cors.preflight("https://page.example", method));
        }
        assertEquals(Map.of("Vary", "Origin"), cors.preflight("https://page.example", "DELETE"));
        assertEquals(Map.of("Vary", "Origin"), cors.preflight("https://evil.example", "POST"));
    }

    @Test
    void wildcardsAndLooseOriginsStopTheStart() {
        for (String bad : new String[] {null, "", "  ", "*", "null", "page.example", "http://page.example", "https://page.example/",
                "https://page.example?x", "https://page.example#x", "https://me@page.example", "https://Page.example", "ftp://localhost",
                "https://", "https://a b", "https:page"}) {
            assertThrows(IllegalArgumentException.class, () -> Cors.parse(bad), String.valueOf(bad));
        }
    }
}
