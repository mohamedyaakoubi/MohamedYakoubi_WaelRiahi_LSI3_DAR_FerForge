package tn.fss.ferforge.gateway;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Which web pages may use the gateway from a browser (threat model T66; ASVS v5.0.0-3.4.2, 4.4.2).
 * The allowed origins are a fixed list given at start, each {@code https://host} or
 * {@code http://localhost:port} for local tests; {@code *} and {@code null} are refused. An answer
 * names the caller's origin only when it is on the list, and never allows credentials: the gateway
 * uses no cookie. The same list decides which pages may open the WebSocket.
 */
final class Cors {

    static final String METHODS = "GET, POST, OPTIONS";
    static final String HEADERS = "Content-Type";

    private final Set<String> origins;

    Cors(Set<String> origins) {
        for (String origin : origins) {
            check(origin);
        }
        this.origins = Set.copyOf(origins);
    }

    /** Parses a comma-separated list of origins, as given in the gateway's settings. */
    static Cors parse(String list) {
        if (list == null || list.isBlank()) {
            throw new IllegalArgumentException("set FERFORGE_ALLOWED_ORIGINS to the page's origin, for example https://example.org");
        }
        return new Cors(Set.copyOf(List.of(list.strip().split("\\s*,\\s*"))));
    }

    boolean allowed(String origin) {
        return origin != null && origins.contains(origin);
    }

    /** Headers for an answer to a request from {@code origin}: empty when it is not allowed. */
    Map<String, String> headers(String origin) {
        if (!allowed(origin)) {
            return Map.of("Vary", "Origin");
        }
        return Map.of("Access-Control-Allow-Origin", origin, "Vary", "Origin");
    }

    /** Headers for a preflight request: only for an allowed origin and a method the gateway serves. */
    Map<String, String> preflight(String origin, String method) {
        if (!allowed(origin) || !("GET".equals(method) || "POST".equals(method))) {
            return Map.of("Vary", "Origin");
        }
        Map<String, String> headers = new LinkedHashMap<>(headers(origin));
        headers.put("Access-Control-Allow-Methods", METHODS);
        headers.put("Access-Control-Allow-Headers", HEADERS);
        headers.put("Access-Control-Max-Age", "600");
        return headers;
    }

    private static void check(String origin) {
        URI uri;
        try {
            uri = new URI(origin);
        } catch (Exception e) {
            throw new IllegalArgumentException("not an origin: " + origin);
        }
        boolean https = "https".equals(uri.getScheme());
        boolean localHttp = "http".equals(uri.getScheme()) && ("localhost".equals(uri.getHost()) || "127.0.0.1".equals(uri.getHost()));
        if (!(https || localHttp) || uri.getHost() == null || uri.getRawPath() == null || !uri.getRawPath().isEmpty()
                || uri.getRawQuery() != null || uri.getRawFragment() != null || uri.getRawUserInfo() != null
                || !origin.equals(origin.toLowerCase(java.util.Locale.ROOT))) {
            throw new IllegalArgumentException("not an allowed origin (https://host, or http://localhost:port): " + origin);
        }
    }
}
