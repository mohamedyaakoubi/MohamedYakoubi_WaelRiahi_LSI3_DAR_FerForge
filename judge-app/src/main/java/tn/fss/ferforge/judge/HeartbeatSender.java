package tn.fss.ferforge.judge;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.SocketException;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import tn.fss.ferforge.common.crypto.ClientIdentity;
import tn.fss.ferforge.common.presence.Heartbeat;

/**
 * Tells the server every 2 s that this judge's app is open and connected (design F7): one signed
 * UDP heartbeat to the presence port on the private network, sent only once the judge has
 * enrolled. The sequence number follows this laptop's clock and always grows within a run; after
 * a restart it starts from the clock again, so it stays above the last one the server saw, unless
 * the clock was set back, which the organizer's console then shows. The judge bot uses it too.
 */
public final class HeartbeatSender implements AutoCloseable {

    static final long EVERY_MILLIS = 2_000;

    private final DatagramSocket socket;
    private final InetSocketAddress server;
    private final ClientIdentity identity;
    private final LongSupplier wallClock;
    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "judge-heartbeat");
        thread.setDaemon(true);
        return thread;
    });
    private long lastSeq;

    public HeartbeatSender(InetSocketAddress server, ClientIdentity identity, LongSupplier wallClock) throws SocketException {
        this.socket = new DatagramSocket();
        this.server = server;
        this.identity = identity;
        this.wallClock = wallClock;
    }

    public void start() {
        executor.scheduleAtFixedRate(this::beat, 0, EVERY_MILLIS, TimeUnit.MILLISECONDS);
    }

    /** Sends one heartbeat if the judge has enrolled; true when it was sent. */
    synchronized boolean beat() {
        Optional<String> judgeId = identity.id();
        if (judgeId.isEmpty()) {
            return false;
        }
        long seq = Math.max(lastSeq + 1, wallClock.getAsLong());
        lastSeq = seq;
        byte[] packet = Heartbeat.sign(identity.privateKey(), identity.spaceId(), judgeId.get(), seq).toPacket();
        try {
            socket.send(new DatagramPacket(packet, packet.length, server));
            return true;
        } catch (IOException | IllegalArgumentException e) {
            return false; // no network for now: the next heartbeat tries again
        }
    }

    @Override
    public void close() {
        executor.shutdownNow();
        socket.close();
    }
}
