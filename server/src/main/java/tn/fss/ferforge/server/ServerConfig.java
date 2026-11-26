package tn.fss.ferforge.server;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Server settings, read from environment variables so the same image runs on a laptop and on the
 * cloud machine. Enrollment codes are secrets: they are never logged.
 */
public record ServerConfig(Path dataDir, int registryPort, int objectPort, String brokerBind, String roundId,
                           List<String> teams, long roundSeconds, Map<String, String> enrollmentCodes) {

    public static ServerConfig fromEnvironment(Map<String, String> env) {
        return new ServerConfig(
                Path.of(env.getOrDefault("FERFORGE_DATA", "data")),
                Integer.parseInt(env.getOrDefault("FERFORGE_RMI_PORT", "1099")),
                Integer.parseInt(env.getOrDefault("FERFORGE_OBJECT_PORT", "1100")),
                env.getOrDefault("FERFORGE_BROKER_BIND", "tcp://0.0.0.0:61616"),
                env.getOrDefault("FERFORGE_ROUND_ID", "R1"),
                Arrays.stream(env.getOrDefault("FERFORGE_TEAMS", "team-A,team-B").split(",")).map(String::trim).toList(),
                Long.parseLong(env.getOrDefault("FERFORGE_ROUND_SECONDS", "3600")),
                parseCodes(env.getOrDefault("FERFORGE_ENROLL_CODES", "")));
    }

    /**
     * "judge-1:CODE1,judge-2:CODE2" to {CODE1: judge-1, CODE2: judge-2}. Incomplete pairs are skipped.
     * A code or a judge listed twice stops the start: one would silently replace the other. The
     * error never quotes a code.
     */
    static Map<String, String> parseCodes(String text) {
        Map<String, String> codes = new LinkedHashMap<>();
        for (String pair : text.split(",")) {
            String[] parts = pair.trim().split(":", 2);
            if (parts.length == 2 && !parts[0].isBlank() && !parts[1].isBlank()) {
                String judge = parts[0].trim();
                if (codes.containsValue(judge)) {
                    throw new IllegalArgumentException("judge " + judge + " has two enrollment codes");
                }
                if (codes.put(parts[1].trim(), judge) != null) {
                    throw new IllegalArgumentException("an enrollment code is listed twice");
                }
            }
        }
        return codes;
    }
}
