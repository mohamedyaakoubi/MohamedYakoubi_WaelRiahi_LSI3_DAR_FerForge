package tn.fss.ferforge.server.presence;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.DatagramChannel;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import tn.fss.ferforge.common.presence.Heartbeat;
import tn.fss.ferforge.server.core.Clock;

/**
 * Receives heartbeats on a UDP port of the private network (design F7; threat model T38 to T40).
 * The checks run cheapest first: the size, the sender's rate (at most 5 packets a second per
 * address), the packet's shape, a known judge, a new sequence number, and only then the signature
 * (ASVS v5.0.0-2.4.1, 15.2.2). Every dropped packet is counted by reason in {@link Presence}.
 */
public final class PresenceListener implements AutoCloseable {

    static final int MAX_PER_SECOND = 5;
    private static final long SECOND_NANOS = 1_000_000_000L;
    private static final long CLOSE_WAIT_MILLIS = 2_000;
    static final int MAX_TRACKED_ADDRESSES = 10_000;

    private final DatagramChannel channel;
    private final Presence presence;
    private final Function<String, Optional<String>> keyOfJudge;
    private final Clock clock;
    private final Map<InetAddress, long[]> rates = new HashMap<>(); // address -> {window start, packets in it}
    private final Thread thread;

    private PresenceListener(DatagramChannel channel, Presence presence, Function<String, Optional<String>> keyOfJudge, Clock clock) {
        this.channel = channel;
        this.presence = presence;
        this.keyOfJudge = keyOfJudge;
        this.clock = clock;
        this.thread = new Thread(this::receive, "presence-listener");
        thread.setDaemon(true);
    }

    /** Binds the port and starts receiving on a thread of its own. */
    public static PresenceListener start(InetSocketAddress bind, Presence presence, Function<String, Optional<String>> keyOfJudge,
                                         Clock clock) throws IOException {
        DatagramChannel channel = DatagramChannel.open().bind(bind);
        PresenceListener listener = new PresenceListener(channel, presence, keyOfJudge, clock);
        listener.thread.start();
        return listener;
    }

    /** The port actually bound (useful when 0 asked for any free port). */
    public int port() throws IOException {
        return ((InetSocketAddress) channel.getLocalAddress()).getPort();
    }

    private void receive() {
        ByteBuffer buffer = ByteBuffer.allocate(Heartbeat.MAX_BYTES + 1); // a longer datagram is cut, then dropped as too large
        while (channel.isOpen()) {
            try {
                buffer.clear();
                SocketAddress from = channel.receive(buffer);
                buffer.flip();
                byte[] packet = new byte[buffer.remaining()];
                buffer.get(packet);
                handle(packet, packet.length, ((InetSocketAddress) from).getAddress(), clock.monotonicNanos());
            } catch (ClosedChannelException closed) {
                return;
            } catch (IOException | RuntimeException e) {
                presence.drop("could not be read"); // one bad packet never stops the listener
            }
        }
    }

    void handle(byte[] packet, int length, InetAddress from, long nowNanos) {
        if (length > Heartbeat.MAX_BYTES) {
            presence.drop("too large");
            return;
        }
        if (!allowed(from, nowNanos)) {
            presence.drop("too many from one address");
            return;
        }
        Heartbeat beat;
        try {
            beat = Heartbeat.parse(packet, length);
        } catch (RuntimeException e) {
            presence.drop("not a heartbeat");
            return;
        }
        String who = who(beat.spaceId(), beat.judgeId()); // judge ids repeat across spaces; the pair does not
        Optional<String> key = keyOfJudge.apply(who);
        if (key.isEmpty()) {
            presence.drop("unknown judge");
            return;
        }
        if (!presence.isNew(who, beat.seq())) {
            presence.drop("old or repeated sequence number");
            return;
        }
        if (!beat.verify(key.get())) {
            presence.drop("bad signature");
            return;
        }
        presence.accept(who, beat.seq(), nowNanos);
    }

    /** A judge across spaces: "space/judge". Judge ids never hold a "/", so the pair splits back. */
    public static String who(String spaceId, String judgeId) {
        return spaceId + "/" + judgeId;
    }

    /** At most {@value #MAX_PER_SECOND} packets in each one-second window per address. */
    private synchronized boolean allowed(InetAddress from, long nowNanos) {
        if (rates.size() >= MAX_TRACKED_ADDRESSES && !rates.containsKey(from)) {
            rates.values().removeIf(window -> nowNanos - window[0] >= SECOND_NANOS);
            if (rates.size() >= MAX_TRACKED_ADDRESSES) {
                rates.clear(); // that many addresses within one second: bounded memory wins
            }
        }
        long[] window = rates.computeIfAbsent(from, a -> new long[] {nowNanos, 0});
        if (nowNanos - window[0] >= SECOND_NANOS) {
            window[0] = nowNanos;
            window[1] = 0;
        }
        return ++window[1] <= MAX_PER_SECOND;
    }

    /** How many addresses the rate table holds (bounded by {@value #MAX_TRACKED_ADDRESSES}). */
    synchronized int trackedAddresses() {
        return rates.size();
    }

    /**
     * Closes the port and waits for the listening thread to end. While that thread is blocked in
     * receive, the JDK defers the real close until it has woken up (DatagramChannelImpl, JDK 25), so
     * without the wait the port could still be taken when this method returns.
     */
    @Override
    public void close() throws IOException {
        channel.close();
        try {
            thread.join(CLOSE_WAIT_MILLIS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
