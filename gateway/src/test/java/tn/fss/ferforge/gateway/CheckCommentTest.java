package tn.fss.ferforge.gateway;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.dto.CheckAnswer;
import tn.fss.ferforge.common.dto.CheckRequest;
import tn.fss.ferforge.common.json.CanonicalJson;
import tn.fss.ferforge.common.rmi.AiService;

/**
 * F14 a, T70, T76: the browser's comment check goes through the gateway to the server's AI service
 * unchanged, signature included, so the server checks it and caps the spending as for the judge app.
 */
class CheckCommentTest {

    private static final String PAGE = "https://page.example";

    @TempDir
    Path dir;

    private final List<CheckRequest> received = new ArrayList<>();
    private CheckAnswer answer = CheckAnswer.working();
    private GatewayApi api;

    @BeforeEach
    void setUp() throws Exception {
        Files.writeString(dir.resolve("journal.jsonl"), "");
        Files.writeString(dir.resolve("feedback.jsonl"), "");
        AiService ai = (space, request) -> {
            received.add(request);
            return answer;
        };
        long now = 1_000_000_000L;
        api = new GatewayApi(new RankingFeed(), new RecordView(dir.resolve("journal.jsonl"), dir.resolve("feedback.jsonl"), () -> now),
                new ServerLink(FakeScoreService::new, () -> ai, Duration.ofSeconds(20), () -> now), Cors.parse(PAGE),
                () -> Map.of("state", "off"), () -> now);
    }

    private static Map<String, Object> request(Object mark) {
        return Map.of("judgeId", "rev-1", "requestId", "req-1", "criterionId", "subject", "markTenths", mark,
                "comment", "Clear subject,\nwell argued.", "nonce", "n1",
                "signature", Base64.getEncoder().encodeToString(new byte[64]));
    }

    private GatewayApi.Answer post(Map<String, Object> body) {
        return api.handle(new GatewayApi.Request("POST", "/api/check-comment", Map.of(), PAGE, "application/json", "POST",
                CanonicalJson.bytes(body), "1.1.1.1"));
    }

    @Test
    void theSignedRequestReachesTheServerUnchanged() {
        GatewayApi.Answer a = post(request(20));
        assertEquals(200, a.status(), a.json());
        assertEquals(Map.of("state", "working", "consistent", true, "text", ""), CanonicalJson.read(a.json()));
        CheckRequest r = received.get(0);
        assertEquals(List.of("rev-1", "req-1", "subject", 20, "Clear subject,\nwell argued.", "n1"),
                List.of(r.judgeId(), r.requestId(), r.criterionId(), r.markTenths(), r.comment(), r.nonce()));
        assertArrayEquals(new byte[64], r.signature());
    }

    @Test
    void theAnswerIsPassedBack() {
        answer = CheckAnswer.ready(false, "The comment praises the work but the mark is 0.");
        assertEquals(Map.of("state", "ready", "consistent", false, "text", "The comment praises the work but the mark is 0."),
                CanonicalJson.read(post(request(0)).json()));
    }

    @Test
    void aMalformedRequestNeverReachesTheServer() {
        assertEquals(400, post(request("twenty")).status());
        assertEquals(400, post(Map.of("judgeId", "rev-1")).status());
        assertTrue(received.isEmpty());
    }
}
