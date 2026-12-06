package tn.fss.ferforge.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.json.CanonicalJson;
import tn.fss.ferforge.common.score.ScorePayload;

/**
 * The browser and the server must sign the same bytes (ADR 0018). Both sides check the same file:
 * this test for Java, {@code web/test/canonical.test.ts} for the page.
 */
@SuppressWarnings("unchecked")
class CanonicalContractTest {

    private static Map<String, Object> file() throws Exception {
        return CanonicalJson.read(Files.readString(Path.of("..", "web", "test", "canonical-cases.json")));
    }

    @Test
    void everyCaseIsWrittenAsTheFileSays() throws Exception {
        List<Map<String, Object>> cases = (List<Map<String, Object>>) file().get("cases");
        assertFalse(cases.isEmpty());
        for (Map<String, Object> c : cases) {
            assertEquals(c.get("canonical"), CanonicalJson.write(c.get("value")), (String) c.get("name"));
        }
    }

    @Test
    void theSignedBytesAreTheOnesTheServerChecks() throws Exception {
        Map<String, Object> f = (Map<String, Object>) file().get("feedback");
        Map<String, Object> v = (Map<String, Object>) f.get("value");
        Feedback words = new Feedback((Map<String, String>) v.get("comments"), (String) v.get("works"), (String) v.get("improve"),
                (Map<String, String>) v.get("bonus"));
        assertEquals(f.get("sha256"), ScorePayload.feedbackHash(words));

        Map<String, Object> e = (Map<String, Object>) file().get("evaluation");
        Map<String, Object> s = (Map<String, Object>) e.get("value");
        assertEquals(e.get("canonical"), new String(ScorePayload.signedBytes((String) s.get("scoreId"), (String) s.get("roundId"),
                (String) s.get("teamId"), (String) s.get("judgeId"), (Map<String, Integer>) s.get("marks"), ScorePayload.bonusIds(words),
                ScorePayload.feedbackHash(words), (String) s.get("nonce")), StandardCharsets.UTF_8));

        Map<String, Object> r = (Map<String, Object>) file().get("readFeedback");
        Map<String, Object> q = (Map<String, Object>) r.get("value");
        assertEquals(r.get("canonical"), new String(FeedbackAccess.signedBytes((String) q.get("judgeId"), (String) q.get("challenge")),
                StandardCharsets.UTF_8));
    }
}
