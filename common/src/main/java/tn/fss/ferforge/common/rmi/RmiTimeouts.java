package tn.fss.ferforge.common.rmi;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.rmi.server.RMISocketFactory;

/**
 * Time limits on RMI calls for the client programs (judge app, bot, organizer tool, console). Read in
 * the JDK 25 source (sun/rmi/transport/tcp/TCPChannel.java): the response limit
 * {@code sun.rmi.transport.tcp.responseTimeout} is 0 by default, meaning wait forever, and the
 * default socket factory connects with no limit, so a call to a machine that vanished waited until
 * TCP gave up (34 s measured in slice S3). The JDK reads the property once, so {@link #install()}
 * must run at the very start of {@code main}, before any RMI call.
 */
public final class RmiTimeouts {

    /** The longest a call may wait for its answer; the slowest real call (a submit) took 0.4 s. */
    public static final int RESPONSE_MILLIS = 15_000;

    /** The longest a new connection may take. */
    public static final int CONNECT_MILLIS = 5_000;

    private RmiTimeouts() {}

    public static void install() {
        System.setProperty("sun.rmi.transport.tcp.responseTimeout", String.valueOf(RESPONSE_MILLIS));
        System.setProperty("sun.rmi.transport.tcp.handshakeTimeout", String.valueOf(CONNECT_MILLIS));
        try {
            RMISocketFactory.setSocketFactory(new Factory(CONNECT_MILLIS));
        } catch (IOException | IllegalStateException alreadySet) {
            // the factory can be set once per JVM; a second install keeps the first
        }
    }

    /** Opens client sockets with a connect limit and a read limit; server sockets as usual. */
    static final class Factory extends RMISocketFactory {

        private final int connectMillis;

        Factory(int connectMillis) {
            this.connectMillis = connectMillis;
        }

        @Override
        public Socket createSocket(String host, int port) throws IOException {
            Socket socket = new Socket();
            try {
                socket.connect(new InetSocketAddress(host, port), connectMillis);
                socket.setSoTimeout(RESPONSE_MILLIS);
                return socket;
            } catch (IOException e) {
                socket.close();
                throw e;
            }
        }

        @Override
        public ServerSocket createServerSocket(int port) throws IOException {
            return new ServerSocket(port);
        }
    }
}
