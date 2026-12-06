package tn.fss.ferforge.gateway;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tn.fss.ferforge.common.record.RecordChain;

/**
 * What the public page shows of one record (threat model T61; ASVS v5.0.0-8.2.3, 15.3.1). The page
 * is team-facing, so it never shows a judge id, a reviewer's own team, a public key, a code
 * fingerprint, a signature or an organizer command: together they would tell a team who reviewed
 * it. Each record type has an allow-list of fields, and only plain values of the expected kind are
 * copied; a type that is not listed (for example one a later slice adds) shows its type, position,
 * time and fingerprints only. The full record stays available to auditors as a file.
 */
final class PublicRecord {

    private static final Map<String, Set<String>> FIELDS = Map.of(
            "event-created", Set.of("eventId", "title", "teams"),
            "team-on-time", Set.of("teamId", "onTime"),
            "round-opened", Set.of("roundId", "teams", "durationSeconds", "openedMillis"),
            "round-extended", Set.of("roundId", "extraSeconds", "reason"),
            "round-closed", Set.of("roundId"),
            "round-resumed", Set.of("roundId", "remainingMillis"),
            "score", Set.of("roundId", "teamId", "marks", "bonus"));

    /** The fields an event's teams may show. */
    private static final Set<String> TEAM_FIELDS = Set.of("id", "name", "onTime");

    private PublicRecord() {}

    static Map<String, Object> of(RecordChain.Link link) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("position", link.position());
        out.put("type", link.type());
        out.put("serverMillis", link.serverMillis());
        out.put("prev", link.prevHash());
        out.put("hash", link.hash());
        Map<String, Object> fields = new LinkedHashMap<>();
        for (String name : FIELDS.getOrDefault(link.type(), Set.of())) {
            Object value = plain(name, link.payload().get(name));
            if (value != null) {
                fields.put(name, value);
            }
        }
        out.put("fields", fields);
        return out;
    }

    /** A copy of a plain value: text, number, true or false, a list of texts, numbers by name, or teams. */
    private static Object plain(String name, Object value) {
        if (value instanceof String || value instanceof Number || value instanceof Boolean) {
            return value;
        }
        if ("marks".equals(name) && value instanceof Map<?, ?> marks) {
            Map<String, Object> out = new LinkedHashMap<>();
            marks.forEach((k, v) -> {
                if (k instanceof String key && v instanceof Number n) {
                    out.put(key, n);
                }
            });
            return out;
        }
        if ("teams".equals(name) && value instanceof List<?> list) {
            List<Object> out = new ArrayList<>();
            for (Object item : list) {
                if (item instanceof String s) {
                    out.add(s);
                } else if (item instanceof Map<?, ?> team) {
                    Map<String, Object> t = new LinkedHashMap<>();
                    team.forEach((k, v) -> {
                        if (TEAM_FIELDS.contains(k) && (v instanceof String || v instanceof Boolean)) {
                            t.put((String) k, v);
                        }
                    });
                    out.add(t);
                }
            }
            return out;
        }
        if ("bonus".equals(name) && value instanceof List<?> list) {
            return list.stream().filter(String.class::isInstance).toList();
        }
        return null;
    }
}
