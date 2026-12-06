package tn.fss.ferforge.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Threat model T54 and failure rows 4m: the TCP side of the bridge, on a real socket. */
class LineServerTest {

    private LineServer server;
    private final List<Socket> sockets = new ArrayList<>();

    @AfterEach
    void tearDown() throws Exception {
        for (Socket s : sockets) {
            s.close();
        }
        if (server != null) {
            server.close();
        }
    }

    private LineServer start(LineServer.Handler handler, int maxConnections, int maxLineBytes, int idleMillis) throws Exception {
        server = LineServer.start(new InetSocketAddress("127.0.0.1", 0), handler, maxConnections, maxLineBytes, idleMillis);
        return server;
    }

    private Socket connect() throws Exception {
        Socket s = new Socket("127.0.0.1", server.port());
        s.setSoTimeout(5_000);
        sockets.add(s);
        return s;
    }

    private static void send(Socket s, String line) throws Exception {
        OutputStream out = s.getOutputStream();
        out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private static BufferedReader reader(Socket s) throws Exception {
        return new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
    }

    @Test
    void eachLineGetsOneAnswerOnTheSameConnection() throws Exception {
        start(line -> "echo " + line, 4, 100, 5_000);
        Socket s = connect();
        BufferedReader in = reader(s);
        send(s, "one");
        assertEquals("echo one", in.readLine());
        send(s, "two");
        assertEquals("echo two", in.readLine());
    }

    @Test
    void aLineOverTheLimitIsAnsweredAndTheConnectionClosed() throws Exception {
        AtomicInteger handled = new AtomicInteger();
        start(line -> {
            handled.incrementAndGet();
            return "ok";
        }, 4, 10, 5_000);
        Socket s = connect();
        BufferedReader in = reader(s);
        send(s, "12345678901");
        assertEquals("{\"ok\":false,\"error\":\"request too long\"}", in.readLine());
        assertNull(in.readLine(), "closed");
        assertEquals(0, handled.get());
    }

    @Test
    void connectionsBeyondTheLimitAreToldBusy() throws Exception {
        start(line -> "ok", 2, 100, 5_000);
        Socket a = connect();
        Socket b = connect();
        send(a, "x");
        send(b, "x");
        assertEquals("ok", reader(a).readLine());
        assertEquals("ok", reader(b).readLine());
        Socket c = connect();
        BufferedReader in = reader(c);
        assertEquals("{\"ok\":false,\"error\":\"busy\"}", in.readLine());
        assertNull(in.readLine());
        a.close();
        Socket d = null;
        for (int i = 0; i < 50; i++) { // a's place frees up as soon as the server sees it closed
            d = connect();
            send(d, "y");
            String answer = reader(d).readLine();
            if ("ok".equals(answer)) {
                break;
            }
            d = null;
            Thread.sleep(20);
        }
        assertTrue(d != null, "a freed place is given to a new connection");
    }

    @Test
    void anIdleConnectionIsClosed() throws Exception {
        start(line -> "ok", 4, 100, 200);
        Socket s = connect();
        long start = System.nanoTime();
        assertNull(reader(s).readLine());
        assertTrue(System.nanoTime() - start < 3_000_000_000L);
    }

    @Test
    void aHandlerThatThrowsDoesNotStopTheServer() throws Exception {
        start(line -> {
            if (line.equals("bad")) {
                throw new IllegalStateException("detail");
            }
            return "ok";
        }, 4, 100, 5_000);
        Socket s = connect();
        BufferedReader in = reader(s);
        send(s, "bad");
        assertEquals("{\"ok\":false,\"error\":\"analysis failed\"}", in.readLine());
        send(s, "good");
        assertEquals("ok", in.readLine());
    }

    @Test
    void closingEndsOpenConnectionsAndAcceptsNoMore() throws Exception {
        start(line -> "ok", 4, 100, 60_000);
        int port = server.port();
        Socket s = connect();
        BufferedReader in = reader(s);
        send(s, "x");
        assertEquals("ok", in.readLine());
        server.close();
        server = null;
        assertTrue(Thread.getAllStackTraces().keySet().stream().noneMatch(t -> t.getName().equals("bridge-accept")),
                "the listening thread has ended when close returns, so the port is really closed");
        try {
            assertNull(in.readLine(), "the open connection ends at once, not after its idle time");
        } catch (java.net.SocketTimeoutException e) {
            throw new AssertionError("the open connection stayed open after close", e);
        } catch (java.net.SocketException e) {
            // "connection reset": the connection also ended at once, only less politely
        }
        assertThrows(ConnectException.class, () -> new Socket("127.0.0.1", port).close());
    }
}
