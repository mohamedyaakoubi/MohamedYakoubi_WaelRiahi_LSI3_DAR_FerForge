package tn.fss.ferforge.server.fairness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Failure rows 4m and threat model T54: the score server's side of the line protocol, on real sockets. */
class BridgeClientTest {

    private interface Script {
        void run(String request, OutputStream out) throws Exception;
    }

    private static final Map<String, Object> REQUEST = Map.of("roundId", "R1");

    private final BlockingQueue<String> received = new LinkedBlockingQueue<>();
    private ServerSocket listener;

    @AfterEach
    void tearDown() throws IOException {
        if (listener != null) {
            listener.close();
        }
    }

    /** A bridge that answers every connection with the script, then closes it. */
    private BridgeClient client(Duration limit, int maxBytes, Script script) throws IOException {
        listener = new ServerSocket(0, 10, InetAddress.getLoopbackAddress());
        Thread thread = new Thread(() -> {
            while (!listener.isClosed()) {
                try (Socket s = listener.accept()) {
                    String line = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8)).readLine();
                    if (line != null) {
                        received.add(line);
                        script.run(line, s.getOutputStream());
                    }
                } catch (Exception e) {
                    // the client left, or the test is over
                }
            }
        });
        thread.setDaemon(true);
        thread.start();
        return new BridgeClient(InetSocketAddress.createUnresolved("127.0.0.1", listener.getLocalPort()), limit, maxBytes);
    }

    private BridgeClient answering(String text) throws IOException {
        return client(Duration.ofSeconds(5), 1_000, (request, out) -> out.write(text.getBytes(StandardCharsets.UTF_8)));
    }

    private static String failure(BridgeClient client) {
        return assertThrows(BridgeClient.Failed.class, () -> client.analyse(REQUEST)).getMessage();
    }

    @Test
    void theReportComesBackAndEachCallOpensItsOwnConnection() throws Exception {
        BridgeClient client = answering("{\"ok\":true,\"report\":{\"roundId\":\"R1\",\"flags\":[]}}\n");
        assertEquals(Map.of("roundId", "R1", "flags", List.of()), client.analyse(REQUEST));
        assertEquals("{\"op\":\"analyse\",\"request\":{\"roundId\":\"R1\"}}", received.take());
        assertEquals("R1", client.analyse(REQUEST).get("roundId"), "a bridge that closed or restarted in between changes nothing");
    }

    @Test
    void theBridgesReasonIsPassedOn() throws Exception {
        assertEquals("busy", failure(answering("{\"ok\":false,\"error\":\"busy\"}\n")));
    }

    @Test
    void aBridgeThatIsDownIsUnavailable() throws Exception {
        // a port this test holds without listening: nothing answers on it, and no other test can take it
        // (a closed listener's port could be taken at once by another test running at the same time)
        try (Socket held = new Socket()) {
            held.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            BridgeClient client = new BridgeClient(InetSocketAddress.createUnresolved("127.0.0.1", held.getLocalPort()),
                    Duration.ofSeconds(5), 1_000);
            assertEquals("fairness service unavailable", failure(client));
        }
        assertEquals("fairness service unavailable", failure(new BridgeClient(
                InetSocketAddress.createUnresolved("no-such-host.invalid", 7070), Duration.ofSeconds(5), 1_000)));
    }

    @Test
    void anAnswerCutInTheMiddleIsNoAnswer() throws Exception {
        // the cut text is sound JSON on purpose: only the missing line end shows the cut
        assertEquals("the fairness service's answer was cut", failure(answering("{\"ok\":true,\"report\":{\"roundId\":\"R1\"}}")));
    }

    @Test
    void anythingButAnAnswerIsRefused() throws Exception {
        for (String text : List.of("hello\n", "[1]\n", "{\"ok\":true}\n", "{\"ok\":true,\"report\":5}\n", "{\"ok\":false}\n", "{\"ok\":\"true\",\"report\":{}}\n")) {
            assertEquals("the fairness service's answer cannot be read", failure(answering(text)), text);
            listener.close();
        }
    }

    @Test
    void theAnswersSizeIsLimitedAtItsExactValue() throws Exception {
        // longer than the request, which has the same limit
        String answer = "{\"ok\":true,\"report\":{\"roundId\":\"R1\",\"software\":\"a longer answer\"}}";
        Script script = (request, out) -> out.write((answer + "\n").getBytes(StandardCharsets.UTF_8));
        assertEquals("R1", client(Duration.ofSeconds(5), answer.length(), script).analyse(REQUEST).get("roundId"));
        listener.close();
        assertEquals("the fairness service's answer is too long", failure(client(Duration.ofSeconds(5), answer.length() - 1, script)));
    }

    @Test
    void aLongAnswerArrivesInSeveralReadsAndARequestMayFillTheLimit() throws Exception {
        String padding = "y".repeat(20_000);
        String answer = "{\"ok\":true,\"report\":{\"roundId\":\"R1\",\"software\":\"" + padding + "\"}}";
        BridgeClient client = client(Duration.ofSeconds(5), 30_000, (request, out) -> {
            byte[] bytes = (answer + "\n").getBytes(StandardCharsets.UTF_8);
            out.write(bytes, 0, 5_000);
            out.flush();
            Thread.sleep(100);
            out.write(bytes, 5_000, bytes.length - 5_000);
        });
        assertEquals(padding, client.analyse(REQUEST).get("software"));
        int exact = "{\"op\":\"analyse\",\"request\":{\"roundId\":\"R1\"}}".length();
        listener.close();
        BridgeClient tight = client(Duration.ofSeconds(5), exact, (request, out) -> out.write("{\"ok\":false,\"error\":\"x\"}\n".getBytes(StandardCharsets.UTF_8)));
        assertEquals("x", failure(tight), "a request of exactly the limit is sent");
    }

    @Test
    void aRequestTheBridgeWouldRefuseForItsSizeIsNotSent() throws Exception {
        BridgeClient client = client(Duration.ofSeconds(5), 100, (request, out) -> out.write('\n'));
        assertEquals("the round has too many evaluations to analyse",
                assertThrows(BridgeClient.Failed.class, () -> client.analyse(Map.of("roundId", "x".repeat(100)))).getMessage());
        assertTrue(received.isEmpty());
    }

    @Test
    void aSlowOrDrippingAnswerStopsAtTheTimeLimit() throws Exception {
        BridgeClient silent = client(Duration.ofMillis(300), 1_000, (request, out) -> Thread.sleep(3_000));
        long start = System.nanoTime();
        assertEquals("timed out", failure(silent));
        assertTrue(System.nanoTime() - start < 2_000_000_000L);
        listener.close();
        // one byte now and then would reset a plain read timeout each time
        BridgeClient dripping = client(Duration.ofMillis(400), 1_000, (request, out) -> {
            for (int i = 0; i < 40; i++) {
                out.write(' ');
                out.flush();
                Thread.sleep(100);
            }
        });
        start = System.nanoTime();
        assertEquals("timed out", failure(dripping));
        assertTrue(System.nanoTime() - start < 2_000_000_000L);
    }
}
