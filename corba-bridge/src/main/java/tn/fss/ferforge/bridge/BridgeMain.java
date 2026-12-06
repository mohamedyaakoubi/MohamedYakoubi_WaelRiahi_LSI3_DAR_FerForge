package tn.fss.ferforge.bridge;

import java.net.InetSocketAddress;
import java.util.Map;
import java.util.Properties;
import org.omg.CORBA.ORB;

/**
 * Starts the CORBA bridge (design section 3.3, ADR 0017). Settings: {@code FERFORGE_BRIDGE_PORT}
 * (default 7070) and {@code FERFORGE_FAIRNESS_CORBALOC} (default
 * {@code corbaloc::fairness:2809/FerForgeFairness}). Its port belongs on the machine's container
 * network only (threat model T55).
 */
public final class BridgeMain {

    private static final int MAX_CONNECTIONS = 4;
    private static final int MAX_LINE_BYTES = 4 * 1024 * 1024;
    private static final int IDLE_MILLIS = 30_000;
    private static final long CALL_MILLIS = 60_000;

    private BridgeMain() {}

    /** The bridge never reads Java serialization, so nothing of it may be accepted (threat model T53). */
    static void requireSerialFilter(String value) {
        if (!"!*".equals(value)) {
            throw new IllegalStateException("start the bridge with -Djdk.serialFilter=!* (it never reads Java serialization)");
        }
    }

    public static void main(String[] args) throws Exception {
        requireSerialFilter(System.getProperty("jdk.serialFilter"));
        Map<String, String> env = System.getenv();
        int port = Integer.parseInt(env.getOrDefault("FERFORGE_BRIDGE_PORT", "7070"));
        String corbaloc = env.getOrDefault("FERFORGE_FAIRNESS_CORBALOC", "corbaloc::fairness:2809/FerForgeFairness");
        ORB orb = ORB.init(new String[0], new Properties());
        Bridge bridge = new Bridge(new CorbaAnalyser(orb, corbaloc), CALL_MILLIS);
        LineServer server = LineServer.start(new InetSocketAddress("0.0.0.0", port), bridge::handle,
                MAX_CONNECTIONS, MAX_LINE_BYTES, IDLE_MILLIS);
        System.out.println("Fer forge CORBA bridge ready on port " + server.port() + ", fairness service " + corbaloc);
    }
}
