package tn.fss.ferforge.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.record.RecordChain;

/** Public record pages never tell who reviewed whom (threat model T61). */
class PublicRecordTest {

    @SuppressWarnings("unchecked")
    private static Map<String, Object> shown(String type, Map<String, Object> payload) {
        RecordChain.Link link = RecordChain.link(3, type, payload, 1234, "p");
        Map<String, Object> out = PublicRecord.of(link);
        assertEquals(Map.of("position", 3L, "type", type, "serverMillis", 1234L, "prev", "p", "hash", link.hash(),
                "fields", out.get("fields")), out);
        return (Map<String, Object>) out.get("fields");
    }

    /** The fields given, plus every field that must never be shown. */
    private static Map<String, Object> withSecrets(Map<String, Object> fields) {
        Map<String, Object> all = new HashMap<>(fields);
        for (String name : List.of("judgeId", "ownTeam", "publicKey", "codeHash", "signature", "scoreId", "feedbackHash", "nonce")) {
            all.put(name, "SECRET");
        }
        all.put("command", Map.of("argsJson", "SECRET"));
        return all;
    }

    @Test
    void eachTypeShowsItsListedFieldsOnly() {
        Map<String, Map<String, Object>> types = Map.of(
                "score", Map.of("roundId", "R1", "teamId", "t", "marks", Map.of("subject", 25), "bonus", List.of("box")),
                "event-created", Map.of("eventId", "e", "title", "T", "teams", List.of(Map.of("id", "t", "name", "N", "onTime", true))),
                "team-on-time", Map.of("teamId", "t", "onTime", false),
                "round-opened", Map.of("roundId", "R1", "teams", List.of("t"), "durationSeconds", 60, "openedMillis", 9L),
                "round-extended", Map.of("roundId", "R1", "extraSeconds", 60, "reason", "power cut"),
                "round-closed", Map.of("roundId", "R1"),
                "round-resumed", Map.of("roundId", "R1", "remainingMillis", 5L));
        types.forEach((type, fields) -> assertEquals(fields, shown(type, withSecrets(fields)), type));
    }

    @Test
    void enrollmentsCodesAndUnknownTypesShowNothing() {
        for (String type : List.of("code-issued", "code-revoked", "judge-enrolled", "organizer-enrolled", "added-by-a-later-slice")) {
            assertEquals(Map.of(), shown(type, withSecrets(Map.of("roundId", "R1"))), type);
        }
    }

    @Test
    void nothingUnexpectedRidesInsideAListedField() {
        Map<String, Object> payload = Map.of("roundId", Map.of("judgeId", "SECRET"), "teamId", List.of("SECRET"),
                "marks", Map.of("subject", 25, "judgeId", "SECRET"), "bonus", List.of("box", Map.of("judgeId", "SECRET")));
        assertEquals(Map.of("marks", Map.of("subject", 25), "bonus", List.of("box")), shown("score", payload));
        Map<String, Object> event = Map.of("teams", List.of(Map.of("id", "t", "name", List.of("SECRET"), "members", "SECRET"), 7));
        assertEquals(Map.of("teams", List.of(Map.of("id", "t"))), shown("event-created", event));
    }
}
