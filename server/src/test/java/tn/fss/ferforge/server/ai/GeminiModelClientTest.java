package tn.fss.ferforge.server.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.GoogleCredentials;
import com.sun.net.httpserver.HttpServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * F15: what the real Gemini client sends and counts, over real HTTP to a local stand-in for Google.
 * If the single-attempt or the time-limit test fails after an SDK update, read its RetryInterceptor
 * and ApiClient again before changing anything here.
 */
class GeminiModelClientTest {

    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final List<String> paths = new CopyOnWriteArrayList<>();
    private HttpServer google;
    private int status = 200;
    private String body = "";
    private long delayMillis;

    @BeforeEach
    void setUp() throws Exception {
        google = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        google.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread thread = new Thread(r);
            thread.setDaemon(true);
            return thread;
        }));
        google.createContext("/", exchange -> {
            requests.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            paths.add(exchange.getRequestURI().getPath());
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] answer = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        google.start();
    }

    @AfterEach
    void tearDown() {
        google.stop(0);
    }

    private GeminiModelClient client(Duration limit) {
        AccessToken token = new AccessToken("test-token", Date.from(Instant.now().plusSeconds(3_600)));
        return GeminiModelClient.at("http://127.0.0.1:" + google.getAddress().getPort(), GoogleCredentials.create(token), limit);
    }

    private static final ModelClient.Prompt PROMPT = new ModelClient.Prompt("gemini-3.8-flash", "Be brief.", "Say hello.", 1_500);

    @Test
    void thinkingIsCountedAsOutputBecauseItIsBilledAsOutput() throws Exception {
        body = "{\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":[{\"text\":\"Hello.\"}]},\"finishReason\":\"STOP\"}],"
                + "\"usageMetadata\":{\"promptTokenCount\":12,\"candidatesTokenCount\":3,\"thoughtsTokenCount\":240,\"totalTokenCount\":255}}";
        try (GeminiModelClient client = client(Duration.ofSeconds(10))) {
            assertEquals(new ModelClient.Reply("Hello.", 12, 243), client.generate(PROMPT));
        }
        assertTrue(paths.get(0).contains("/locations/eu/") && paths.get(0).contains("gemini-3.8-flash"), paths.get(0));
        assertTrue(requests.get(0).contains("\"maxOutputTokens\":1500"), requests.get(0));
        assertTrue(requests.get(0).contains("\"thinkingLevel\":\"HIGH\""), requests.get(0));
        assertTrue(requests.get(0).contains("Be brief."), requests.get(0));
    }

    @Test
    void aFailedCallIsMadeOnceNotFiveTimes() {
        status = 503;
        body = "{\"error\":{\"code\":503,\"message\":\"overloaded\",\"status\":\"UNAVAILABLE\"}}";
        try (GeminiModelClient client = client(Duration.ofSeconds(10))) {
            assertThrows(Exception.class, () -> client.generate(PROMPT));
        }
        assertEquals(1, requests.size(), "the SDK's own default is 5 attempts, each of which may be billed");
    }

    @Test
    void anAnswerThatDoesNotComeEndsAtTheTimeLimit() {
        delayMillis = 8_000;
        long start = System.nanoTime();
        try (GeminiModelClient client = client(Duration.ofMillis(700))) {
            assertThrows(Exception.class, () -> client.generate(PROMPT));
        }
        long millis = (System.nanoTime() - start) / 1_000_000;
        assertTrue(millis < 5_000, "the SDK's own default is no limit; this ended after " + millis + " ms");
    }

    @Test
    void anAnswerWithoutTextIsAnErrorThatNamesTheReasonOnly() {
        body = "{\"candidates\":[{\"finishReason\":\"SAFETY\"}],\"usageMetadata\":{\"promptTokenCount\":12,\"totalTokenCount\":12}}";
        try (GeminiModelClient client = client(Duration.ofSeconds(10))) {
            String message = assertThrows(java.io.IOException.class, () -> client.generate(PROMPT)).getMessage();
            assertEquals("the model gave no complete text (SAFETY)", message);
            assertFalse(message.contains("Say hello"));
        }
    }

    @Test
    void anAnswerCutAtTheOutputLimitIsNotUsed() {
        body = "{\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":[{\"text\":\"Hel\"}]},\"finishReason\":\"MAX_TOKENS\"}],"
                + "\"usageMetadata\":{\"promptTokenCount\":12,\"candidatesTokenCount\":1,\"thoughtsTokenCount\":1499,\"totalTokenCount\":1512}}";
        try (GeminiModelClient client = client(Duration.ofSeconds(10))) {
            assertEquals("the model gave no complete text (MAX_TOKENS)",
                    assertThrows(java.io.IOException.class, () -> client.generate(PROMPT)).getMessage());
        }
    }

    @Test
    void anAnswerWithoutATokenCountIsRefusedSinceItCannotBePriced() {
        body = "{\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":[{\"text\":\"Hello.\"}]},\"finishReason\":\"STOP\"}]}";
        try (GeminiModelClient client = client(Duration.ofSeconds(10))) {
            assertEquals("the model's answer has no token count",
                    assertThrows(java.io.IOException.class, () -> client.generate(PROMPT)).getMessage());
        }
    }
}
