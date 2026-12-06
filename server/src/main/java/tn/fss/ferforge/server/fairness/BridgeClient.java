package tn.fss.ferforge.server.fairness;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import tn.fss.ferforge.common.json.CanonicalJson;

/**
 * The score server's side of the TCP link to the CORBA bridge (design section 3.3): one JSON
 * request and one JSON answer, each on one line. Each analysis opens its own connection, so a bridge
 * that restarted is simply found again. Size and time are limited (threat model T54), and an answer
 * counts only when it is one whole line (failure rows 4m).
 */
public final class BridgeClient {

    /** No report came back; the message is fit to show the organizer. */
    public static final class Failed extends Exception {
        private static final long serialVersionUID = 1L;

        public Failed(String reason) {
            super(reason);
        }
    }

    private static final int CONNECT_MILLIS = 5_000;

    private final InetSocketAddress address;
    private final Duration limit;
    private final int maxBytes;

    /**
     * @param address the bridge's host and port; the name is looked up again for each call
     * @param limit how long to wait for the whole answer
     * @param maxBytes the longest request and the longest answer
     */
    public BridgeClient(InetSocketAddress address, Duration limit, int maxBytes) {
        this.address = address;
        this.limit = limit;
        this.maxBytes = maxBytes;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> analyse(Map<String, Object> request) throws Failed {
        byte[] line = CanonicalJson.bytes(Map.of("op", "analyse", "request", request));
        if (line.length > maxBytes) {
            throw new Failed("the round has too many evaluations to analyse");
        }
        Map<String, Object> answer;
        try {
            answer = CanonicalJson.read(exchange(line));
        } catch (IllegalArgumentException e) {
            throw new Failed("the fairness service's answer cannot be read");
        }
        if (Boolean.TRUE.equals(answer.get("ok")) && answer.get("report") instanceof Map<?, ?> report) {
            return (Map<String, Object>) report;
        }
        if (Boolean.FALSE.equals(answer.get("ok")) && answer.get("error") instanceof String error) {
            throw new Failed(error);
        }
        throw new Failed("the fairness service's answer cannot be read");
    }

    private String exchange(byte[] line) throws Failed {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(address.getHostString(), address.getPort()), CONNECT_MILLIS);
            socket.getOutputStream().write(line);
            socket.getOutputStream().write('\n');
            return readLine(socket, System.nanoTime() + limit.toNanos());
        } catch (SocketTimeoutException e) {
            throw new Failed("timed out");
        } catch (IOException e) {
            throw new Failed("fairness service unavailable");
        }
    }

    /** One whole line before the deadline; each read gets only the time that is left. */
    private String readLine(Socket socket, long deadlineNanos) throws IOException, Failed {
        InputStream in = socket.getInputStream();
        ByteArrayOutputStream answer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        while (true) {
            long leftMillis = (deadlineNanos - System.nanoTime()) / 1_000_000;
            if (leftMillis <= 0) {
                throw new SocketTimeoutException();
            }
            socket.setSoTimeout((int) leftMillis);
            int count = in.read(chunk);
            if (count < 0) {
                throw new Failed("the fairness service's answer was cut");
            }
            for (int i = 0; i < count; i++) {
                if (chunk[i] == '\n') {
                    return answer.toString(StandardCharsets.UTF_8);
                }
                if (answer.size() == maxBytes) {
                    throw new Failed("the fairness service's answer is too long");
                }
                answer.write(chunk[i]);
            }
        }
    }
}
