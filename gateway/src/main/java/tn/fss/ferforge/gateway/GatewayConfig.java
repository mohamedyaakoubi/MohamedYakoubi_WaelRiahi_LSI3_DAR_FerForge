package tn.fss.ferforge.gateway;

import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The gateway's settings, from environment variables. The gateway holds no secret. It is given the
 * record and the comments as two files, never their folder: the server's private receipt key lives
 * in that folder (design section 13, threat model T20).
 */
record GatewayConfig(String bindHost, int port, String serverHost, int registryPort, int brokerPort, Path record,
                     Path comments, Path digests, Cors cors, Set<String> trustedProxies, Optional<Path> webDir,
                     Optional<AnchorSource> anchors, Optional<Path> spacesDir) {

    /** The ledger topic to compare the record with, and this event's name in the anchors. */
    record AnchorSource(String topic, String event) {}

    private static final Pattern TOPIC = Pattern.compile("\\d{1,10}\\.\\d{1,10}\\.\\d{1,12}");

    static GatewayConfig fromEnvironment(Map<String, String> env) {
        String proxies = env.getOrDefault("FERFORGE_TRUSTED_PROXIES", "").strip();
        Set<String> trusted = proxies.isEmpty() ? Set.of() : Set.of(proxies.split("\\s*,\\s*"));
        for (String proxy : trusted) {
            if (!ClientAddress.isIpLiteral(proxy)) {
                throw new IllegalArgumentException("FERFORGE_TRUSTED_PROXIES must list IP addresses");
            }
        }
        String web = env.getOrDefault("FERFORGE_WEB_DIR", "").strip();
        String spaces = env.getOrDefault("FERFORGE_SPACES_DIR", "").strip();
        String topic = env.getOrDefault("FERFORGE_HEDERA_TOPIC", "").strip();
        String event = env.getOrDefault("FERFORGE_ANCHOR_EVENT", "").strip();
        if (topic.isEmpty() != event.isEmpty() || !topic.isEmpty() && !TOPIC.matcher(topic).matches()) {
            throw new IllegalArgumentException("set FERFORGE_HEDERA_TOPIC (like 0.0.1234) and FERFORGE_ANCHOR_EVENT together, or neither");
        }
        return new GatewayConfig(
                env.getOrDefault("FERFORGE_GATEWAY_HOST", "127.0.0.1"),
                port(env, "FERFORGE_GATEWAY_PORT", 8080),
                env.getOrDefault("FERFORGE_HOST", "localhost"),
                port(env, "FERFORGE_RMI_PORT", 1099),
                port(env, "FERFORGE_BROKER_PORT", 61616),
                Path.of(env.getOrDefault("FERFORGE_RECORD_FILE", "data/journal.jsonl")),
                Path.of(env.getOrDefault("FERFORGE_COMMENTS_FILE", "data/feedback.jsonl")),
                Path.of(env.getOrDefault("FERFORGE_DIGESTS_FILE", "data/digests.jsonl")),
                Cors.parse(env.get("FERFORGE_ALLOWED_ORIGINS")),
                trusted,
                web.isEmpty() ? Optional.empty() : Optional.of(Path.of(web)),
                topic.isEmpty() ? Optional.empty() : Optional.of(new AnchorSource(topic, event)),
                // the other spaces' records (tenants): a folder holding records and comments only, never a key
                spaces.isEmpty() ? Optional.empty() : Optional.of(Path.of(spaces)));
    }

    private static int port(Map<String, String> env, String name, int usual) {
        String text = env.getOrDefault(name, String.valueOf(usual)).strip();
        if (!text.matches("\\d{1,5}") || Integer.parseInt(text) > 65_535) {
            throw new IllegalArgumentException(name + " must be a port number");
        }
        return Integer.parseInt(text);
    }
}
