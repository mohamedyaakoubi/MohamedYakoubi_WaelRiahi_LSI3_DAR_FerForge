package tn.fss.ferforge.gateway;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.rmi.ConnectException;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.EnrollResult;
import tn.fss.ferforge.common.dto.Receipt;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.common.grid.Grids;
import tn.fss.ferforge.common.json.CanonicalJson;

/** Every path, method and refusal of the gateway, without a network (threat model T60 to T69). */
class GatewayApiTest {

    private static final String PAGE = "https://page.example";
    private static final String JSON = "application/json";

    @TempDir
    Path dir;

    private long now = 3_600_000_000_000L;
    private final RecordFixture f = new RecordFixture();
    private final FakeScoreService service = new FakeScoreService();
    private final RankingFeed feed = new RankingFeed();
    private GatewayApi api;

    @BeforeEach
    void aSmallEvent() throws Exception {
        f.reviewer("rev-1", "team-01");
        f.reviewer("rev-2", "team-02");
        f.score("s1", "rev-2", "R1", "team-01", "words of round one");
        f.score("s2", "rev-2", "R2", "team-01", "words of round two");
        write();
        api = new GatewayApi(feed, new RecordView(dir.resolve("journal.jsonl"), dir.resolve("feedback.jsonl"), () -> now),
                new ServerLink(() -> service, Duration.ofSeconds(20), () -> now), Cors.parse(PAGE), () -> Map.of("state", "off"), () -> now);
    }

    private void write() throws Exception {
        Files.writeString(dir.resolve("journal.jsonl"), RecordFixture.text(f.record));
        Files.writeString(dir.resolve("feedback.jsonl"), RecordFixture.text(f.comments));
    }

    private GatewayApi.Answer call(String method, String path, String origin, String type, byte[] body, String address) {
        return api.handle(new GatewayApi.Request(method, path, Map.of(), origin, type, "POST", body, address));
    }

    private GatewayApi.Answer get(String path, Map<String, List<String>> query) {
        return api.handle(new GatewayApi.Request("GET", path, query, PAGE, null, null, new byte[0], "1.1.1.1"));
    }

    private GatewayApi.Answer get(String path) {
        return get(path, Map.of());
    }

    private GatewayApi.Answer post(String path, Map<String, Object> body) {
        return call("POST", path, PAGE, JSON, CanonicalJson.bytes(body), "1.1.1.1");
    }

    private static Map<String, Object> json(GatewayApi.Answer a) {
        return CanonicalJson.read(a.json());
    }

    private static void error(int status, String part, GatewayApi.Answer a) {
        assertEquals(status, a.status(), a.json());
        assertTrue(((String) json(a).get("error")).contains(part), a.json());
        SecurityHeaders.api().forEach((name, value) -> assertEquals(value, a.headers().get(name)));
    }

    private static Map<String, Object> enrollment() {
        return Map.of("code", "ABCD", "publicKey", Ed25519Keys.encodePublic(Ed25519Keys.generate().getPublic()));
    }

    @Test
    void theRankingIsTheLatestOne() {
        assertEquals(Map.of("type", "none"), json(get("/api/ranking")));
        feed.accept(RankingFeedTest.event(4));
        GatewayApi.Answer a = get("/api/ranking");
        assertEquals(200, a.status());
        assertEquals(RankingFeedTest.event(4), a.json());
        assertEquals(PAGE, a.headers().get("Access-Control-Allow-Origin"));
        assertEquals("no-store", a.headers().get("Cache-Control"));
        assertNull(call("GET", "/api/ranking", "https://evil.example", null, null, "1").headers().get("Access-Control-Allow-Origin"));
        assertEquals(200, call("HEAD", "/api/ranking", null, null, null, "1").status());
    }

    @Test
    void theRoundComesFromTheServer() {
        assertEquals(Map.of("roundId", "R2", "open", true, "remainingMillis", 1234, "nonce", "nonce", "serverPublicKey", "server-key",
                "teams", List.of(Map.of("id", "team-01", "name", "Team 1")), "grid", Map.of()), json(get("/api/round")));
    }

    @Test
    @SuppressWarnings("unchecked")
    void theGridKeepsEverythingTheFormNeeds() throws Exception {
        Map<String, Object> file = CanonicalJson.read(Files.readString(Path.of("..", "grids", "peer-review-dar-2026.json")));
        Map<String, Object> grid = CanonicalJson.read(CanonicalJson.write(GatewayApi.gridMap(Grids.fromMap(file))));
        assertEquals(file.get("criteria"), grid.get("criteria"), "labels in English and French, maximum and step");
        assertEquals(((Map<String, Object>) file.get("bonus")).get("items"), grid.get("bonusItems"));
        assertEquals(file.get("system"), grid.get("systemItems"));
        assertEquals(List.of(file.get("id"), file.get("title"), "peer", 20, 10, true, true, 300),
                List.of(grid.get("id"), grid.get("title"), grid.get("mode"), grid.get("bonusMaxTenths"), grid.get("bonusTenthsPerItem"),
                        grid.get("commentWhenExtreme"), grid.get("finalCommentRequired"), grid.get("maxTotalTenths")));
    }

    @Test
    void theAuditIsNumbersAndTheAnchorsState() {
        Map<String, Object> a = json(get("/api/audit"));
        assertEquals(List.of(true, 6, 2, Map.of("state", "off")), List.of(a.get("ok"), a.get("records"), a.get("scoresVerified"), a.get("anchors")));
    }

    @Test
    @SuppressWarnings("unchecked")
    void recordPagesAreBoundedAndNameNoReviewer() {
        GatewayApi.Answer all = get("/api/record");
        assertEquals(6, json(all).get("total"));
        assertEquals(6, ((List<Object>) json(all).get("entries")).size());
        for (String secret : List.of("rev-1", "rev-2", "hash-", f.publicKey("rev-1"), "signature", "words of")) {
            assertFalse(all.json().contains(secret), secret);
        }
        Map<String, Object> page = json(get("/api/record", Map.of("from", List.of("4"), "limit", List.of("1"))));
        assertEquals(4, page.get("from"));
        assertEquals(List.of(4), ((List<Map<String, Object>>) page.get("entries")).stream().map(e -> e.get("position")).toList());
        assertEquals(List.of(), json(get("/api/record", Map.of("from", List.of("999999999999")))).get("entries"));
        assertEquals(200, get("/api/record", Map.of("limit", List.of("100"))).status());
        error(400, "limit", get("/api/record", Map.of("limit", List.of("101"))));
        error(400, "limit", get("/api/record", Map.of("limit", List.of("0"))));
        error(400, "at most once", get("/api/record", Map.of("from", List.of("1", "2"))));
        error(400, "at most once", get("/api/record", Map.of("judge", List.of("rev-1"))));
        error(400, "whole number", get("/api/record", Map.of("from", List.of("-1"))));
    }

    @Test
    void onlyListedPathsAndMethodsAnswer() {
        error(404, "no such path", get("/api/judges"));
        error(404, "no such path", get("/"));
        for (String method : List.of("POST", "PUT", "TRACE")) {
            GatewayApi.Answer a = call(method, "/api/audit", PAGE, JSON, null, "1");
            error(405, "method", a);
            assertEquals("GET, HEAD, OPTIONS", a.headers().get("Allow"));
        }
        error(405, "method", get("/api/enroll"));
        assertEquals("POST, OPTIONS", get("/api/enroll").headers().get("Allow"));
    }

    @Test
    void aPreflightIsAnsweredForTheListedPageOnly() {
        GatewayApi.Answer a = call("OPTIONS", "/api/enroll", PAGE, null, null, "1");
        assertEquals(204, a.status());
        assertEquals("", a.json());
        assertEquals("GET, POST, OPTIONS", a.headers().get("Access-Control-Allow-Methods"));
        assertNull(call("OPTIONS", "/api/enroll", "https://evil.example", null, null, "1").headers().get("Access-Control-Allow-Methods"));
    }

    @Test
    void anActionFromAnotherPageOrWithoutJsonNeverReachesTheServer() {
        byte[] body = CanonicalJson.bytes(enrollment());
        error(403, "not allowed", call("POST", "/api/enroll", "https://evil.example", JSON, body, "1"));
        for (String type : new String[] {null, "text/plain", "application/x-www-form-urlencoded", "application/jsonx"}) {
            error(415, "JSON", call("POST", "/api/enroll", PAGE, type, body, "1"));
        }
        error(413, "too large", call("POST", "/api/enroll", PAGE, JSON, new byte[WebJson.MAX_BODY_BYTES + 1], "1"));
        error(400, "JSON", call("POST", "/api/enroll", PAGE, JSON, new byte[WebJson.MAX_BODY_BYTES], "1"));
        error(400, "no body", call("POST", "/api/enroll", PAGE, JSON, null, "1"));
        error(400, "exactly", post("/api/enroll", Map.of("code", "x")));
        assertEquals(0, service.enrollments.get());
        assertEquals(200, call("POST", "/api/enroll", null, " Application/JSON; charset=UTF-8", body, "1").status(),
                "a program that is no browser sends no origin");
    }

    @Test
    void requestsAreLimitedPerAddress() {
        for (int i = 0; i < GatewayApi.POSTS_PER_MINUTE; i++) {
            assertEquals(200, post("/api/challenge", Map.of()).status());
        }
        error(429, "too many", post("/api/challenge", Map.of()));
        for (int i = 0; i < GatewayApi.GETS_PER_MINUTE; i++) {
            assertEquals(200, get("/api/ranking").status());
        }
        error(429, "too many", get("/api/ranking"));
        assertEquals(200, call("GET", "/api/ranking", PAGE, null, null, "2.2.2.2").status());
        now += 60_000_000_000L;
        assertEquals(200, get("/api/ranking").status());
        assertEquals(200, post("/api/challenge", Map.of()).status());
    }

    @Test
    void anEnrollmentAnswersWithTheReviewersOwnTeamAtOnce() throws Exception {
        get("/api/audit"); // the record was read a moment ago, before this enrollment
        f.reviewer("rev-7", "team-04");
        write();
        service.enrollment = new EnrollResult(true, "rev-7", "");
        assertEquals(Map.of("accepted", true, "reason", "", "judgeId", "rev-7", "ownTeam", "team-04", "serverPublicKey", "server-key",
                "spaceId", "main"),
                json(post("/api/enroll", enrollment())));
        service.enrollment = new EnrollResult(true, "judge-without-team", "");
        assertEquals("", json(post("/api/enroll", enrollment())).get("ownTeam"));
    }

    @Test
    void wrongCodesStopBeforeTheServersLimitAndAnOutageIsNoWrongCode() {
        service.failure = new ConnectException("down");
        for (int i = 0; i < 10; i++) {
            error(503, "cannot be reached", post("/api/enroll", enrollment()));
        }
        service.failure = null;
        service.enrollments.set(0);
        for (int i = 0; i < EnrollGuard.PER_ADDRESS_PER_MINUTE; i++) {
            assertEquals(Map.of("accepted", false, "reason", "unknown or used code", "judgeId", "", "ownTeam", "", "serverPublicKey", "", "spaceId", ""),
                    json(post("/api/enroll", enrollment())));
        }
        error(429, "wrong codes", post("/api/enroll", enrollment()));
        assertEquals(EnrollGuard.PER_ADDRESS_PER_MINUTE, service.enrollments.get());
    }

    @Test
    void anEvaluationIsPassedOnUnchangedAndItsReceiptComesBack() {
        byte[] receiptSignature = {1, 2, 3};
        service.receipt = new Receipt("s-1_A", true, "", 12, "abc", 99, receiptSignature);
        assertEquals(Map.of("scoreId", "s-1_A", "accepted", true, "reason", "", "position", 12, "recordHash", "abc",
                "serverSignature", Base64.getEncoder().encodeToString(receiptSignature)), json(post("/api/evaluations", WebInputTest.evaluation())));
        SignedScore sent = WebInput.evaluation(WebInputTest.evaluation());
        assertEquals(sent.feedback(), service.submitted.feedback());
        assertEquals(sent.marks(), service.submitted.marks());
        assertArrayEquals(sent.signature(), service.submitted.signature());
        service.failure = new ConnectException("down");
        error(503, "cannot be reached", post("/api/evaluations", WebInputTest.evaluation()));
        error(503, "cannot be reached", get("/api/round"));
    }

    private GatewayApi.Answer readComments(String judgeId) {
        Map<String, Object> given = json(post("/api/challenge", Map.of()));
        assertEquals(60, given.get("validSeconds"));
        String challenge = (String) given.get("challenge");
        byte[] signature = Ed25519Keys.sign(f.keys.get(judgeId).getPrivate(), FeedbackAccess.signedBytes(judgeId, challenge));
        return post("/api/feedback", Map.of("judgeId", judgeId, "challenge", challenge, "signature", Base64.getEncoder().encodeToString(signature)));
    }

    @Test
    void aTeamReadsItsCommentsOnceTheRoundIsClosed() {
        GatewayApi.Answer during = readComments("rev-1");
        assertEquals("team-01", json(during).get("teamId"));
        assertTrue(during.json().contains("words of round one"));
        assertFalse(during.json().contains("words of round two"), "R2 is open");
        assertFalse(during.json().contains("rev-2"));
        service.open = false;
        now += 2_000_000_000L;
        assertTrue(readComments("rev-1").json().contains("words of round two"));
        error(403, "challenge", post("/api/feedback", Map.of("judgeId", "rev-1", "challenge", "x",
                "signature", Base64.getEncoder().encodeToString(new byte[64]))));
        error(400, "empty object", post("/api/challenge", Map.of("a", 1)));
    }

    @Test
    void challengesRunOutPolitely() {
        for (int i = 0; i < Challenges.MAX_LIVE; i++) {
            call("POST", "/api/challenge", PAGE, JSON, CanonicalJson.bytes(Map.of()), "a" + i / 100);
        }
        error(503, "busy", call("POST", "/api/challenge", PAGE, JSON, CanonicalJson.bytes(Map.of()), "new"));
    }

    @Test
    void anUnexpectedFaultShowsNoDetail() {
        api = new GatewayApi(feed, new RecordView(dir.resolve("a"), dir.resolve("b"), () -> now), null, Cors.parse(PAGE), () -> {
            throw new IllegalStateException("internal detail");
        }, () -> now);
        error(500, "could not answer", get("/api/audit"));
        assertFalse(get("/api/audit").json().contains("internal"));
    }
}
