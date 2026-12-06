package tn.fss.ferforge.gateway;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * The browsers' live connections (design F6; threat model T64; ASVS v5.0.0-2.4.1, 15.2.2). Each
 * ranking from the JMS topic goes to every connection; a new connection first gets the gateway's
 * state ("live" or "reconnecting") and every kept ranking after the number it asked for. Limits:
 * {@link #MAX_TOTAL} connections, {@link #MAX_PER_ADDRESS} per address, a client message of at most
 * {@link #MAX_MESSAGE} characters and at most {@link #MAX_MESSAGES} of them every 10 seconds, and at
 * most {@link #MAX_QUEUE} events waiting to be written to one connection: a reader too slow for that
 * is closed, and it catches up when it comes back. One event is written at a time per connection.
 */
final class LiveHub {

    /** One browser's connection, as the WebSocket library shows it. */
    interface Client {
        String address();

        /** Writes one text message; {@code done} runs once it is written or has failed. */
        void send(String text, Runnable done);

        void close(int code, String reason);
    }

    static final int MAX_TOTAL = 500;
    static final int MAX_PER_ADDRESS = 150; // 100 viewers may share the faculty's one address (N2)
    static final int MAX_MESSAGE = 256;
    static final int MAX_MESSAGES = 20;
    static final long MESSAGE_WINDOW_NANOS = 10_000_000_000L;
    static final int MAX_QUEUE = 16;

    /** WebSocket close codes (RFC 6455, section 7.4.1). */
    static final int POLICY_VIOLATION = 1008;
    static final int TOO_BIG = 1009;
    static final int TRY_AGAIN_LATER = 1013;

    private final class Connection {
        final Client client;
        final Deque<String> queue = new ArrayDeque<>();
        boolean writing;
        boolean closed;
        int closeCode; // set when the hub drops the connection; 0 otherwise
        String closeReason;
        boolean closeSent;
        long windowStart;
        int messages;

        Connection(Client client) {
            this.client = client;
        }
    }

    private final RankingFeed feed;
    private final LongSupplier nanos;
    private final Map<Client, Connection> connections = new HashMap<>();
    private final Map<String, Integer> perAddress = new HashMap<>();
    private boolean live;

    LiveHub(RankingFeed feed, LongSupplier nanos) {
        this.feed = feed;
        this.nanos = nanos;
    }

    /** A new connection asking for events after {@code after}; false if it is refused (and closed). */
    boolean open(Client client, long after) {
        Connection c;
        synchronized (this) {
            int fromAddress = perAddress.getOrDefault(client.address(), 0);
            if (connections.size() >= MAX_TOTAL || fromAddress >= MAX_PER_ADDRESS) {
                c = null;
            } else {
                c = new Connection(client);
                c.windowStart = nanos.getAsLong();
                connections.put(client, c);
                perAddress.put(client.address(), fromAddress + 1);
                enqueue(c, statusJson(live));
                for (String event : feed.after(after, MAX_QUEUE - 1)) {
                    enqueue(c, event);
                }
            }
        }
        if (c == null) {
            client.close(TRY_AGAIN_LATER, "too many connections");
            return false;
        }
        pump(c);
        return true;
    }

    /**
     * A message from a browser: {@code {"after":N}} asks again for the events after N; anything else
     * only counts toward the limit. Too long or too many closes the connection.
     */
    void message(Client client, String text) {
        Connection c;
        synchronized (this) {
            c = connections.get(client);
            if (c == null) {
                return;
            }
            long now = nanos.getAsLong();
            if (now - c.windowStart >= MESSAGE_WINDOW_NANOS) {
                c.windowStart = now;
                c.messages = 0;
            }
            c.messages++;
            Long after = null;
            if (text.length() > MAX_MESSAGE) {
                drop(c, TOO_BIG, "message too long");
            } else if (c.messages > MAX_MESSAGES) {
                drop(c, POLICY_VIOLATION, "too many messages");
            } else {
                after = afterOf(text);
            }
            if (after != null) {
                for (String event : feed.after(after, MAX_QUEUE - 1)) {
                    enqueue(c, event);
                }
            }
        }
        pump(c);
    }

    /** The connection ended (closed by either side or broken). */
    synchronized void closed(Client client) {
        Connection c = connections.remove(client);
        if (c != null) {
            c.closed = true;
            c.queue.clear();
            release(client.address());
        }
    }

    /** A new ranking from the topic, in its browser form, for every connection. */
    void publish(String json) {
        List<Connection> all;
        synchronized (this) {
            all = List.copyOf(connections.values());
            for (Connection c : all) {
                enqueue(c, json);
            }
        }
        all.forEach(this::pump);
    }

    /** The gateway's link to the broker went down ({@code false}) or came back ({@code true}). */
    void status(boolean nowLive) {
        synchronized (this) {
            live = nowLive;
        }
        publish(statusJson(nowLive));
    }

    /** How many addresses have a connection (for tests). */
    synchronized int trackedAddresses() {
        return perAddress.size();
    }

    synchronized int connections() {
        return connections.size();
    }

    private static String statusJson(boolean live) {
        return WebJson.write(Map.of("type", "status", "live", live));
    }

    /** The number in {@code {"after":N}}, or null for any other message. */
    static Long afterOf(String text) {
        try {
            Map<String, Object> m = WebJson.read(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            if (m.size() == 1 && m.get("after") instanceof Number n && (n instanceof Integer || n instanceof Long)
                    && n.longValue() >= 0) {
                return n.longValue();
            }
        } catch (IllegalArgumentException e) {
            // not a request we know: it only counts toward the limit
        }
        return null;
    }

    // ------------------------------------------------------------------ writing, one at a time

    /** Must hold the lock. */
    private void enqueue(Connection c, String text) {
        if (c.closed) {
            return;
        }
        if (c.queue.size() >= MAX_QUEUE) {
            drop(c, TRY_AGAIN_LATER, "too slow; reconnect to catch up");
            return;
        }
        c.queue.addLast(text);
    }

    /** Must hold the lock. Closing happens outside it, from {@link #pump}. */
    private void drop(Connection c, int code, String reason) {
        if (c.closed) {
            return;
        }
        c.closed = true;
        c.closeCode = code;
        c.closeReason = reason;
        connections.remove(c.client);
        release(c.client.address());
    }

    /** Writes the next waiting event, or closes a dropped connection once nothing is being written. */
    private void pump(Connection c) {
        String next = null;
        boolean close = false;
        synchronized (this) {
            if (c.writing) {
                return;
            }
            if (c.closeCode != 0) {
                if (c.closeSent) {
                    return;
                }
                c.closeSent = true;
                close = true;
            } else {
                next = c.queue.pollFirst();
                if (next == null) {
                    return;
                }
                c.writing = true;
            }
        }
        if (close) {
            c.client.close(c.closeCode, c.closeReason);
            return;
        }
        c.client.send(next, () -> {
            synchronized (LiveHub.this) {
                c.writing = false;
            }
            pump(c);
        });
    }

    private void release(String address) {
        perAddress.computeIfPresent(address, (a, n) -> n <= 1 ? null : n - 1);
    }
}
