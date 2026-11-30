package tn.fss.ferforge.server.presence;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import tn.fss.ferforge.messaging.PresenceEvent;
import tn.fss.ferforge.server.core.Clock;

/**
 * The presence side of the server (design F7, F17): the UDP listener, and the picture of who is
 * here, published at a steady pace on the presence topic for the organizer's console. A failed
 * publish is skipped; the next picture is complete again.
 */
public final class PresenceService implements AutoCloseable {

    private final Presence presence = new Presence();
    private final Supplier<Set<String>> judgeIds;
    private final Clock clock;
    private final PresenceListener listener;
    private final ScheduledExecutorService ticker = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "presence-publisher");
        thread.setDaemon(true);
        return thread;
    });

    private PresenceService(InetSocketAddress bind, Function<String, Optional<String>> keyOfJudge, Supplier<Set<String>> judgeIds,
                            Clock clock) throws IOException {
        this.judgeIds = judgeIds;
        this.clock = clock;
        this.listener = PresenceListener.start(bind, presence, keyOfJudge, clock);
    }

    /** Listens on {@code bind} and publishes a picture every {@code every}. */
    public static PresenceService start(InetSocketAddress bind, Function<String, Optional<String>> keyOfJudge,
                                        Supplier<Set<String>> judgeIds, Clock clock, Duration every,
                                        Consumer<PresenceEvent> publish) throws IOException {
        PresenceService service = new PresenceService(bind, keyOfJudge, judgeIds, clock);
        service.ticker.scheduleAtFixedRate(() -> {
            try {
                publish.accept(service.picture());
            } catch (RuntimeException e) {
                // the broker may be restarting; the next picture is complete again
            }
        }, every.toMillis(), every.toMillis(), TimeUnit.MILLISECONDS);
        return service;
    }

    /** Who is here now: one line per enrolled judge, and the heartbeats dropped, by reason. */
    public PresenceEvent picture() {
        List<PresenceEvent.Judge> judges = presence.snapshot(judgeIds.get(), clock.monotonicNanos()).stream()
                .map(row -> new PresenceEvent.Judge(row.judgeId(), row.online(), row.secondsSinceLastSeen())).toList();
        return new PresenceEvent(judges, presence.dropped());
    }

    public int port() throws IOException {
        return listener.port();
    }

    @Override
    public void close() throws IOException {
        ticker.shutdownNow();
        listener.close();
    }
}
