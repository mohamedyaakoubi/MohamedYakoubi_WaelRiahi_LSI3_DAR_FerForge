package tn.fss.ferforge.common.rmi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import org.junit.jupiter.api.Test;

/**
 * Threat model, failure rows S1 and S3: a call to a server that stopped answering, or a machine that
 * vanished, ends after a time limit instead of waiting until TCP gives up (34 s measured).
 */
class RmiTimeoutsTest {

    @Test
    void installingSetsTheResponseLimitTheJdkReads() {
        RmiTimeouts.install();
        assertEquals(String.valueOf(RmiTimeouts.RESPONSE_MILLIS), System.getProperty("sun.rmi.transport.tcp.responseTimeout"));
        assertEquals(String.valueOf(RmiTimeouts.CONNECT_MILLIS), System.getProperty("sun.rmi.transport.tcp.handshakeTimeout"));
        RmiTimeouts.install(); // twice is harmless: the socket factory can be set only once per JVM
    }

    @Test
    void theFactoryConnectsToALiveServer() throws Exception {
        try (ServerSocket server = new ServerSocket(0); Socket socket = new RmiTimeouts.Factory(2_000).createSocket("127.0.0.1", server.getLocalPort())) {
            assertTrue(socket.isConnected());
            assertEquals(RmiTimeouts.RESPONSE_MILLIS, socket.getSoTimeout(), "a read never waits longer than the response limit");
        }
    }

    @Test
    void aConnectionThatNeverCompletesEndsAtTheLimit() {
        // a non-routable address: the SYN gets no answer, the case of a machine that vanished
        long start = System.nanoTime();
        IOException e = assertThrows(IOException.class, () -> new RmiTimeouts.Factory(300).createSocket("10.255.255.1", 1099));
        long millis = (System.nanoTime() - start) / 1_000_000;
        assertTrue(millis < 5_000, "ended after " + millis + " ms");
        assertTrue(e instanceof SocketTimeoutException || e.getMessage() != null, "a timeout, or the network refusing at once");
    }
}
