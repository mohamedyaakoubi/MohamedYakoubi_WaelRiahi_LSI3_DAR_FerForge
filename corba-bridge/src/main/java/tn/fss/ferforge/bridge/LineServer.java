package tn.fss.ferforge.bridge;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;

/**
 * The TCP side of the bridge: one request and one answer per line (design section 3.3). It defends
 * against too much input (threat model T54): a byte limit per line, a limit on connections (one
 * more is told "busy" and closed), and a time limit on every read, after which an idle connection
 * is closed.
 */
public final class LineServer implements AutoCloseable {

    /** Answers one line with one line. */
    public interface Handler {
        String handle(String line);
    }

    private final ServerSocket listener;
    private final Handler handler;
    private final Semaphore places;
    private final int maxLineBytes;
    private final int idleMillis;
    private final Set<Socket> open = ConcurrentHashMap.newKeySet();
    private Thread acceptor;

    private LineServer(ServerSocket listener, Handler handler, int maxConnections, int maxLineBytes, int idleMillis) {
        this.listener = listener;
        this.handler = handler;
        this.places = new Semaphore(maxConnections);
        this.maxLineBytes = maxLineBytes;
        this.idleMillis = idleMillis;
    }

    public static LineServer start(InetSocketAddress bind, Handler handler, int maxConnections, int maxLineBytes, int idleMillis)
            throws IOException {
        ServerSocket listener = new ServerSocket();
        listener.bind(bind);
        LineServer server = new LineServer(listener, handler, maxConnections, maxLineBytes, idleMillis);
        server.acceptor = new Thread(server::accept, "bridge-accept"); // not a daemon: it keeps the process alive
        server.acceptor.start();
        return server;
    }

    public int port() {
        return listener.getLocalPort();
    }

    private void accept() {
        while (!listener.isClosed()) {
            try {
                Socket socket = listener.accept();
                if (!places.tryAcquire()) {
                    refuse(socket);
                    continue;
                }
                open.add(socket);
                Thread thread = new Thread(() -> serve(socket), "bridge-connection");
                thread.setDaemon(true);
                thread.start();
            } catch (IOException e) {
                // closed, or one connection failed while it was accepted: the loop decides
            }
        }
    }

    private static void refuse(Socket socket) {
        try (Socket s = socket) {
            write(s, Bridge.error("busy"));
        } catch (IOException e) {
            // the caller left first
        }
    }

    private void serve(Socket socket) {
        try (Socket s = socket) {
            s.setSoTimeout(idleMillis);
            InputStream in = new BufferedInputStream(s.getInputStream());
            String line;
            while ((line = next(s, in)) != null) {
                write(s, answer(line));
            }
        } catch (IOException e) {
            // idle for too long, not UTF-8, or the caller left: the connection is closed
        } finally {
            open.remove(socket);
            places.release();
        }
    }

    private String next(Socket s, InputStream in) throws IOException {
        try {
            return LineReader.read(in, maxLineBytes);
        } catch (LineReader.TooLong e) {
            write(s, Bridge.error("request too long"));
            return null;
        }
    }

    private String answer(String line) {
        try {
            return handler.handle(line);
        } catch (RuntimeException e) {
            System.err.println("a request failed: " + e.getClass().getName());
            return Bridge.error("analysis failed");
        }
    }

    private static void write(Socket s, String line) throws IOException {
        s.getOutputStream().write((line + "\n").getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public void close() throws IOException {
        listener.close();
        for (Socket s : open) {
            s.close();
        }
        // While a thread is blocked in accept, the JDK finishes closing the listening socket only when
        // that thread wakes up, so the port could still take a connection right after close returned.
        try {
            acceptor.join(CLOSE_WAIT_MILLIS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static final long CLOSE_WAIT_MILLIS = 2_000;
}
