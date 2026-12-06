package tn.fss.ferforge.gateway;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Headers on every answer of the gateway (threat model T68; ASVS v5.0.0-3.2.1, 3.4.1, 3.4.3 to
 * 3.4.6, 14.3.2). The API answers are data, never pages: a policy that allows nothing, no framing,
 * no content sniffing, no referrer, no caching. The page, when the gateway serves it (local tests),
 * gets a policy that allows its own scripts, styles, fonts and images, and connections to its own
 * origin.
 */
final class SecurityHeaders {

    static final String HSTS = "max-age=31536000; includeSubDomains";

    private SecurityHeaders() {}

    static Map<String, String> api() {
        Map<String, String> headers = common();
        headers.put("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'");
        headers.put("Cache-Control", "no-store");
        return headers;
    }

    /** The page served by the gateway itself: page and API share one origin. */
    static Map<String, String> page() {
        Map<String, String> headers = common();
        headers.put("Content-Security-Policy", PAGE_POLICY);
        headers.put("Cache-Control", "no-cache");
        return headers;
    }

    /** The page's policy: scripts, styles and fonts from its own origin only; no plugin, no frame. */
    static final String PAGE_POLICY = "default-src 'none'; script-src 'self'; style-src 'self'; font-src 'self'; img-src 'self' data:; "
                + "connect-src 'self'; base-uri 'none'; form-action 'none'; "
                + "frame-ancestors 'none'; object-src 'none'";

    private static Map<String, String> common() {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Strict-Transport-Security", HSTS);
        headers.put("X-Content-Type-Options", "nosniff");
        headers.put("Referrer-Policy", "no-referrer");
        headers.put("Cross-Origin-Resource-Policy", "cross-origin");
        headers.put("Permissions-Policy", "camera=(), microphone=(), geolocation=()");
        return headers;
    }
}
