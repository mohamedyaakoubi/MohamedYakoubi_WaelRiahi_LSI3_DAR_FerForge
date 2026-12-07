package tn.fss.ferforge.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.dto.Receipt;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.common.json.CanonicalJson;
import tn.fss.ferforge.common.rmi.OrganizerService;
import tn.fss.ferforge.common.score.CommandPayload;
import tn.fss.ferforge.common.score.ScorePayload;
import tn.fss.ferforge.server.FerForgeServer;
import tn.fss.ferforge.server.ServerConfig;
import tn.fss.ferforge.server.core.Clock;

/**
 * The real score server, broker and registry, the real gateway, and a client that speaks HTTP and
 * WebSocket as a browser does (design F6, F16, F21; threat model T60 to T68).
 */
@Timeout(60)
class GatewayEndToEndTest {

    private static final String PAGE = "https://page.example";
    private static final String ORGANIZER_CODE = "ABCD-EFGH-JKMN-PQRS-TVWX-YZ23";

    @TempDir
    Path dir;

    private final HttpClient http = HttpClient.newHttpClient();
    private final KeyPair organizer = Ed25519Keys.generate();
    private final KeyPair reviewer = Ed25519Keys.generate();
    private OrganizerService organizerService;
    private FerForgeServer server;
    private FerForgeGateway gateway;
    private Map<String, String> codes;
    private long command;
    private Path data;

    private static int freePort() throws Exception {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private CommandResult order(String name, Map<String, Object> args) throws Exception {
        CommandResult result = organizerService.run("main", CommandPayload.sign(organizer.getPrivate(), name, args, ++command));
        assertTrue(result.ok(), result.message());
        return result;
    }

    @BeforeEach
    void start() throws Exception {
        data = dir.resolve("e2e");
        int registry = freePort();
        int broker = freePort();
        server = FerForgeServer.start(ServerConfig.fromEnvironment(Map.of("FERFORGE_ORGANIZER_CODE", ORGANIZER_CODE,
                "FERFORGE_DATA", data.toString(), "FERFORGE_RMI_PORT", "" + registry, "FERFORGE_OBJECT_PORT", "0",
                "FERFORGE_BROKER_BIND", "tcp://127.0.0.1:" + broker, "FERFORGE_PRESENCE_BIND", "127.0.0.1:0")), Clock.SYSTEM);
        var context = FerForgeServer.jndi(registry);
        organizerService = (OrganizerService) context.lookup(OrganizerService.JNDI_NAME);
        context.close();
        assertTrue(organizerService.enrollOrganizer(ORGANIZER_CODE, Ed25519Keys.encodePublic(organizer.getPublic())).accepted());
        order("create-event", Map.of("eventId", "e2e", "title", "Peer review",
                "grid", CanonicalJson.read(Files.readString(Path.of("..", "grids", "peer-review-dar-2026.json"))),
                "teams", List.of(Map.of("id", "team-a", "name", "Team A"), Map.of("id", "team-b", "name", "Team B"))));
        codes = order("issue-codes", Map.of("judges", List.of(Map.of("judgeId", "rev-1", "ownTeam", "team-b"),
                Map.of("judgeId", "rev-2", "ownTeam", "team-a")))).data();
        order("open-round", Map.of("roundId", "R1", "durationSeconds", 600));

        Path web = Files.createDirectories(dir.resolve("web/assets"));
        Files.writeString(dir.resolve("web/index.html"), "<!doctype html><title>page</title>");
        Files.writeString(web.resolve("app.js"), "1");
        Files.writeString(dir.resolve("outside.txt"), "OUTSIDE");
        gateway = new FerForgeGateway(GatewayConfig.fromEnvironment(Map.of("FERFORGE_ALLOWED_ORIGINS", PAGE, "FERFORGE_GATEWAY_PORT", "0",
                "FERFORGE_RMI_PORT", "" + registry, "FERFORGE_BROKER_PORT", "" + broker, "FERFORGE_HOST", "127.0.0.1",
                "FERFORGE_RECORD_FILE", data.resolve("journal.jsonl").toString(),
                "FERFORGE_COMMENTS_FILE", data.resolve("feedback.jsonl").toString(), "FERFORGE_WEB_DIR", dir.resolve("web").toString())));
    }

    @AfterEach
    void stop() throws Exception {
        http.shutdownNow(); // close() would wait for the open WebSockets
        if (gateway != null) {
            gateway.close();
        }
        if (server != null) {
            server.close();
        }
    }

    private HttpRequest.Builder to(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + gateway.port() + path)).header("Origin", PAGE);
    }

    private HttpResponse<String> get(String path) throws Exception {
        return http.send(to(path).build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String path, Object body) throws Exception {
        return http.send(to(path).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(CanonicalJson.write(body))).build(), HttpResponse.BodyHandlers.ofString());
    }

    private Map<String, Object> answer(String path, Object body) throws Exception {
        HttpResponse<String> r = post(path, body);
        assertEquals(200, r.statusCode(), r.body());
        return CanonicalJson.read(r.body());
    }

    /** The messages of one WebSocket, and the code it was closed with. */
    private static final class Live implements WebSocket.Listener {
        final BlockingQueue<Map<String, Object>> messages = new LinkedBlockingQueue<>();
        final BlockingQueue<Integer> closed = new LinkedBlockingQueue<>();
        private final StringBuilder part = new StringBuilder();

        @Override
        public CompletionStage<?> onText(WebSocket socket, CharSequence text, boolean last) {
            part.append(text);
            if (last) {
                messages.add(CanonicalJson.read(part.toString()));
                part.setLength(0);
            }
            socket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket socket, int code, String reason) {
            closed.add(code);
            return null;
        }

        Map<String, Object> next(Predicate<Map<String, Object>> wanted) throws Exception {
            for (Map<String, Object> m; (m = messages.poll(10, TimeUnit.SECONDS)) != null; ) {
                if (wanted.test(m)) {
                    return m;
                }
            }
            throw new AssertionError("the message did not arrive");
        }
    }

    private WebSocket connect(String query, String origin, Live live) {
        WebSocket.Builder builder = http.newWebSocketBuilder();
        if (origin != null) {
            builder.header("Origin", origin);
        }
        return builder.buildAsync(URI.create("ws://127.0.0.1:" + gateway.port() + "/live" + query), live).join();
    }

    private static Map<String, Object> web(SignedScore s) {
        Feedback w = s.feedback();
        return Map.of("scoreId", s.scoreId(), "roundId", s.roundId(), "teamId", s.teamId(), "judgeId", s.judgeId(), "marks", s.marks(),
                "feedback", Map.of("comments", w.comments(), "works", w.works(), "improve", w.improve(), "bonus", w.bonus()),
                "nonce", s.nonce(), "signature", Base64.getEncoder().encodeToString(s.signature()));
    }

    @SuppressWarnings("unchecked")
    private SignedScore evaluation(KeyPair key, String judgeId, String teamId, Map<String, Object> round) {
        Map<String, Integer> marks = new HashMap<>();
        for (Map<String, Object> c : (List<Map<String, Object>>) ((Map<String, Object>) round.get("grid")).get("criteria")) {
            marks.put((String) c.get("id"), (Integer) c.get("maxTenths") - (Integer) c.get("stepTenths"));
        }
        return ScorePayload.sign(key.getPrivate(), UUID.randomUUID().toString(), (String) round.get("roundId"), teamId, judgeId, marks,
                new Feedback(Map.of("subject", "Une idée très claire 👍"), "The live ranking reached every screen at once.",
                        "The video could explain the audit more slowly.", Map.of()), (String) round.get("nonce"));
    }

    private Map<String, Object> enroll(String judgeId, KeyPair key) throws Exception {
        return answer("/api/enroll", Map.of("code", codes.get(judgeId), "publicKey", Ed25519Keys.encodePublic(key.getPublic())));
    }

    private HttpResponse<String> readComments(String judgeId, KeyPair key) throws Exception {
        String challenge = (String) answer("/api/challenge", Map.of()).get("challenge");
        return post("/api/feedback", Map.of("judgeId", judgeId, "challenge", challenge, "signature",
                Base64.getEncoder().encodeToString(Ed25519Keys.sign(key.getPrivate(), FeedbackAccess.signedBytes(judgeId, challenge)))));
    }

    @Test
    void aPeerReviewGoesFromTheBrowserToEveryScreenAndBackToItsTeam() throws Exception {
        Live live = new Live();
        connect("?after=0", PAGE, live);
        live.next(m -> Boolean.TRUE.equals(m.get("live")));

        Map<String, Object> me = enroll("rev-1", reviewer);
        assertEquals("rev-1", me.get("judgeId"));
        assertEquals("team-b", me.get("ownTeam"));
        Map<String, Object> round = CanonicalJson.read(get("/api/round").body());
        SignedScore s = evaluation(reviewer, "rev-1", "team-a", round);

        Map<String, Object> changed = new HashMap<>(web(s));
        changed.put("teamId", "team-b");
        assertEquals("bad signature", answer("/api/evaluations", changed).get("reason"), "nobody on the way can change it (T60)");

        Map<String, Object> receipt = answer("/api/evaluations", web(s));
        assertEquals(true, receipt.get("accepted"), receipt.toString());
        assertTrue(Ed25519Keys.verify((String) me.get("serverPublicKey"), Receipt.signedBytes(s.scoreId(),
                ((Number) receipt.get("position")).longValue(), (String) receipt.get("recordHash")),
                Base64.getDecoder().decode((String) receipt.get("serverSignature"))));
        assertEquals(receipt, answer("/api/evaluations", web(s)), "sent again: the first receipt, counted once (T63)");

        Map<String, Object> ranking = live.next(m -> m.toString().contains("count=1"));
        assertFalse(ranking.toString().contains("count=2"));
        int seq = (Integer) ranking.get("seq");
        Live later = new Live();
        connect("?after=" + (seq - 1), PAGE, later);
        assertEquals(ranking, later.next(m -> "ranking".equals(m.get("type"))), "a browser that comes back catches up");

        KeyPair other = Ed25519Keys.generate();
        assertEquals("team-a", enroll("rev-2", other).get("ownTeam"));
        assertFalse(readComments("rev-2", other).body().contains("Une idée"), "the round is still open (T62)");
        order("close-round", Map.of("roundId", "R1"));
        Thread.sleep(1_100); // the round view is kept for one second
        HttpResponse<String> mine = readComments("rev-2", other);
        assertTrue(mine.body().contains("Une idée très claire 👍"), mine.body());
        assertFalse(mine.body().contains("rev-1"));
        assertFalse(readComments("rev-1", reviewer).body().contains("Une idée"), "team-b reads nothing about team-a");
        assertEquals(403, readComments("rev-2", reviewer).statusCode());

        Map<String, Object> audit = CanonicalJson.read(get("/api/audit").body());
        assertEquals(true, audit.get("ok"), audit.toString());
        assertEquals(1, audit.get("scoresVerified"));
        String record = get("/api/record").body();
        assertTrue(record.contains("\"type\":\"score\""));
        for (String secret : List.of("rev-1", "rev-2", "ownTeam", "codeHash", "signature", "publicKey", "Une idée")) {
            assertFalse(record.contains(secret), secret);
        }
    }

    @Test
    void theWebSocketOpensForTheListedPageOnly() {
        for (String origin : new String[] {null, "https://evil.example", "null"}) {
            assertThrows(CompletionException.class, () -> connect("", origin, new Live()), String.valueOf(origin));
        }
        assertThrows(CompletionException.class, () -> connect("?after=x", PAGE, new Live()));
        connect("", PAGE, new Live());
    }

    @Test
    void aFloodingOrOversizedWebSocketIsClosed() throws Exception {
        Live big = new Live();
        connect("", PAGE, big).sendText("x".repeat(257), true);
        assertEquals(1009, big.closed.poll(10, TimeUnit.SECONDS));
        Live many = new Live();
        WebSocket socket = connect("", PAGE, many);
        for (int i = 0; i < 21; i++) {
            socket.sendText("x", true).join();
        }
        assertEquals(1008, many.closed.poll(10, TimeUnit.SECONDS));
    }

    @Test
    void everyAnswerHasTheSecurityHeadersAndNoServerName() throws Exception {
        for (String path : List.of("/api/ranking", "/api/nothing", "/api/record?from=x")) {
            HttpResponse<String> r = get(path);
            SecurityHeaders.api().forEach((name, value) -> assertEquals(Optional.of(value), r.headers().firstValue(name), path + " " + name));
            assertEquals(Optional.of("application/json; charset=utf-8"), r.headers().firstValue("Content-Type"), path);
            assertEquals(Optional.empty(), r.headers().firstValue("Server"), path);
        }
        assertEquals(413, post("/api/enroll", Map.of("code", "x".repeat(70_000))).statusCode());
        HttpResponse<String> preflight = http.send(to("/api/enroll").header("Access-Control-Request-Method", "POST")
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(Optional.of(PAGE), preflight.headers().firstValue("Access-Control-Allow-Origin"));
        assertEquals(Optional.of("Content-Type"), preflight.headers().firstValue("Access-Control-Allow-Headers"));
    }

    private String raw(String request) throws Exception {
        try (Socket socket = new Socket("127.0.0.1", gateway.port())) {
            socket.setSoTimeout(10_000);
            socket.getOutputStream().write(request.getBytes(StandardCharsets.ISO_8859_1));
            socket.shutdownOutput(); // nothing more to ask: the server answers and closes
            InputStream in = socket.getInputStream();
            return new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
        }
    }

    @Test
    void aBrokenRequestLearnsNothingAboutTheServer() throws Exception {
        for (String request : List.of("GET /api/record?from=%zz HTTP/1.1\r\nHost: x\r\n\r\n", "GET /api/%zz HTTP/1.1\r\nHost: x\r\n\r\n",
                "NONSENSE\r\n\r\n",
                "GET /live HTTP/1.1\r\nHost: x\r\nOrigin: https://evil.example\r\nConnection: Upgrade\r\nUpgrade: websocket\r\n"
                        + "Sec-WebSocket-Version: 13\r\nSec-WebSocket-Key: AAAAAAAAAAAAAAAAAAAAAA==\r\n\r\n",
                "GET /api/ranking HTTP/1.1\r\nHost: x\r\nX: " + "a".repeat(9_000) + "\r\n\r\n")) {
            String answer = raw(request);
            assertTrue(answer.startsWith("HTTP/1.1 4"), answer);
            assertFalse(answer.toLowerCase(java.util.Locale.ROOT).contains("jetty"), answer);
            assertFalse(answer.contains("Exception"), answer);
            assertTrue(answer.contains("X-Content-Type-Options: nosniff"), answer);
        }
    }

    @Test
    void thePageIsServedFromItsFolderOnly() throws Exception {
        HttpResponse<String> page = get("/");
        assertEquals(200, page.statusCode());
        assertTrue(page.body().contains("<title>page</title>"));
        assertEquals(Optional.of(SecurityHeaders.PAGE_POLICY), page.headers().firstValue("Content-Security-Policy"));
        assertEquals(200, get("/assets/app.js").statusCode());
        String changed = page.headers().firstValue("Last-Modified").orElseThrow();
        HttpResponse<String> again = http.send(to("/").header("If-Modified-Since", changed).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(304, again.statusCode(), "a reload asks whether the page changed");
        assertEquals("", again.body());
        for (String path : List.of("/assets/", "/../outside.txt", "/..%2foutside.txt", "/%2e%2e/outside.txt", "/missing.js")) {
            String answer = raw("GET " + path + " HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n");
            assertTrue(answer.startsWith("HTTP/1.1 4"), path + ": " + answer);
            assertFalse(answer.contains("OUTSIDE") || answer.contains("app.js"), path);
        }
        assertTrue(raw("POST / HTTP/1.1\r\nHost: x\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").startsWith("HTTP/1.1 405"));
    }

    @Test
    void browsersAreToldWhenTheScoreServerStops() throws Exception {
        Live live = new Live();
        connect("", PAGE, live);
        live.next(m -> Boolean.TRUE.equals(m.get("live")));
        server.close();
        server = null;
        live.next(m -> Boolean.FALSE.equals(m.get("live")));
        Thread.sleep(1_100);
        HttpResponse<String> r = get("/api/round");
        assertEquals(503, r.statusCode());
        assertTrue(r.body().contains("cannot be reached"), r.body());
    }
}
