package tn.fss.ferforge.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import FerForge.AnalysisReport;
import FerForge.AnalysisRequest;
import FerForge.InvalidRequest;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * One request line in, one answer line out (design section 6, failure rows 4m, ASVS v5.0.0-16.5.1):
 * the answer says ok with the report, or names the problem in a few plain words, never a stack trace.
 */
class BridgeTest {

    private final ExecutorService callers = Executors.newCachedThreadPool();

    @AfterEach
    void tearDown() {
        callers.shutdownNow();
    }

    /** A stand-in for the Python service. */
    private static class FakeAnalyser implements Analyser {
        final AtomicReference<AnalysisRequest> received = new AtomicReference<>();
        volatile RuntimeException failure;
        volatile InvalidRequest refusal;
        volatile CountDownLatch hold;
        volatile CountDownLatch started = new CountDownLatch(1);

        @Override
        public AnalysisReport analyse(AnalysisRequest request) throws InvalidRequest {
            received.set(request);
            started.countDown();
            if (hold != null) {
                try {
                    hold.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (failure != null) {
                throw failure;
            }
            if (refusal != null) {
                throw refusal;
            }
            return Requests.report();
        }

        @Override
        public String version() {
            if (failure != null) {
                throw failure;
            }
            return "fake 1";
        }
    }

    private static JsonNode answer(Bridge bridge, String line) throws Exception {
        String out = bridge.handle(line);
        assertFalse(out.contains("\n"), "an answer is one line");
        return Requests.JSON.readTree(out);
    }

    @Test
    void anAnalysisGoesThroughAndComesBackAsJson() throws Exception {
        FakeAnalyser fake = new FakeAnalyser();
        JsonNode out = answer(new Bridge(fake, 5_000), Requests.analyse(Requests.request()).toString());
        assertTrue(out.get("ok").asBoolean());
        assertEquals("R1", out.get("report").get("roundId").asText());
        assertEquals(4, fake.received.get().evaluations.length);
    }

    @Test
    void pingAnswersWithTheServicesVersion() throws Exception {
        JsonNode out = answer(new Bridge(new FakeAnalyser(), 5_000), "{\"op\":\"ping\"}");
        assertTrue(out.get("ok").asBoolean());
        assertEquals("fake 1", out.get("version").asText());
    }

    @Test
    void aRefusalOfThePythonServiceKeepsItsReason() throws Exception {
        FakeAnalyser fake = new FakeAnalyser();
        fake.refusal = new InvalidRequest("evaluation of unknown team t9");
        JsonNode out = answer(new Bridge(fake, 5_000), Requests.analyse(Requests.request()).toString());
        assertFalse(out.get("ok").asBoolean());
        assertEquals("refused by the fairness service: evaluation of unknown team t9", out.get("error").asText());
    }

    @Test
    void aServiceThatCannotBeReachedIsUnavailable() throws Exception {
        FakeAnalyser fake = new FakeAnalyser();
        fake.failure = new org.omg.CORBA.TRANSIENT("connection refused");
        Bridge bridge = new Bridge(fake, 5_000);
        assertEquals("fairness service unavailable", answer(bridge, Requests.analyse(Requests.request()).toString()).get("error").asText());
        assertEquals("fairness service unavailable", answer(bridge, "{\"op\":\"ping\"}").get("error").asText());
        fake.failure = new org.omg.CORBA.COMM_FAILURE();
        assertEquals("fairness service unavailable", answer(bridge, Requests.analyse(Requests.request()).toString()).get("error").asText());
    }

    @Test
    void anUnexpectedErrorGivesAGenericAnswer() throws Exception {
        FakeAnalyser fake = new FakeAnalyser();
        fake.failure = new IllegalStateException("internal detail 12345");
        PrintStream before = System.err;
        ByteArrayOutputStream log = new ByteArrayOutputStream();
        System.setErr(new PrintStream(log, true));
        JsonNode out;
        try {
            out = answer(new Bridge(fake, 5_000), Requests.analyse(Requests.request()).toString());
        } finally {
            System.setErr(before);
        }
        assertEquals("analysis failed", out.get("error").asText());
        assertFalse(out.toString().contains("12345"));
        assertTrue(log.toString().contains("java.lang.IllegalStateException"), "the log names the kind of error");
        assertFalse(log.toString().contains("12345"), "and never its text, which may quote the request");
    }

    @Test
    void aStoppedCallerGetsAnAnswerAndStaysStopped() throws Exception {
        FakeAnalyser fake = new FakeAnalyser();
        fake.hold = new CountDownLatch(1);
        Bridge bridge = new Bridge(fake, 5_000);
        Thread.currentThread().interrupt();
        String out = bridge.handle(Requests.analyse(Requests.request()).toString());
        assertTrue(Thread.interrupted(), "the interruption is passed on");
        assertEquals("{\"ok\":false,\"error\":\"stopping\"}", out);
        fake.hold.countDown();
    }

    @Test
    void badLinesAreRefusedWithTheRuleTheyBroke() throws Exception {
        Bridge bridge = new Bridge(new FakeAnalyser(), 5_000);
        assertEquals("invalid request: not JSON", answer(bridge, "{nope").get("error").asText());
        assertEquals("invalid request: unknown op", answer(bridge, "{\"op\":\"drop-table\"}").get("error").asText());
        assertEquals("invalid request: unknown op", answer(bridge, "{\"op\":5}").get("error").asText());
        assertEquals("invalid request: unknown op", answer(bridge, "{}").get("error").asText());
        assertEquals("invalid request: unexpected field extra",
                answer(bridge, "{\"op\":\"ping\",\"extra\":1}").get("error").asText());
        assertEquals("invalid request: missing field request", answer(bridge, "{\"op\":\"analyse\"}").get("error").asText());
        assertEquals("invalid request: missing field roundId",
                answer(bridge, "{\"op\":\"analyse\",\"request\":{}}").get("error").asText());
    }

    @Test
    void aSlowAnalysisTimesOutAndKeepsTheBridgeBusyUntilItEnds() throws Exception {
        FakeAnalyser fake = new FakeAnalyser();
        fake.hold = new CountDownLatch(1);
        Bridge bridge = new Bridge(fake, 200);
        long start = System.nanoTime();
        assertEquals("timed out", answer(bridge, Requests.analyse(Requests.request()).toString()).get("error").asText());
        assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(3));
        // the call is still running in the service: a new one would pile up, so it is refused
        assertEquals("busy", answer(bridge, Requests.analyse(Requests.request()).toString()).get("error").asText());
        assertFalse(bridge.idle());
        fake.hold.countDown();
        fake.hold = null;
        for (int i = 0; i < 50 && !bridge.idle(); i++) {
            Thread.sleep(20);
        }
        assertTrue(answer(bridge, Requests.analyse(Requests.request()).toString()).get("ok").asBoolean());
    }

    @Test
    void oneAnalysisAtATime() throws Exception {
        FakeAnalyser fake = new FakeAnalyser();
        fake.hold = new CountDownLatch(1);
        Bridge bridge = new Bridge(fake, 5_000);
        Future<JsonNode> first = callers.submit(() -> answer(bridge, Requests.analyse(Requests.request()).toString()));
        assertTrue(fake.started.await(5, TimeUnit.SECONDS));
        assertEquals("busy", answer(bridge, Requests.analyse(Requests.request()).toString()).get("error").asText());
        assertTrue(answer(bridge, "{\"op\":\"ping\"}").get("ok").asBoolean(), "a ping is not an analysis");
        fake.hold.countDown();
        assertTrue(first.get(5, TimeUnit.SECONDS).get("ok").asBoolean());
    }
}
