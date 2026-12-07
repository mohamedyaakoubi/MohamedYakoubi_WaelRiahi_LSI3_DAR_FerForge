package tn.fss.ferforge.gateway;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Hashtable;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import javax.naming.Context;
import javax.naming.InitialContext;
import tn.fss.ferforge.audit.MirrorNode;
import tn.fss.ferforge.common.rmi.AiService;
import tn.fss.ferforge.common.space.SpaceIds;
import tn.fss.ferforge.common.rmi.ScoreService;
import tn.fss.ferforge.common.security.SerialFilters;
import tn.fss.ferforge.messaging.BrokerUrls;
import tn.fss.ferforge.messaging.EventSubscriber;
import tn.fss.ferforge.messaging.Topics;

/**
 * Starts the web gateway (design section 13): a JMS subscriber that feeds the browsers, an RMI client
 * for enrollments and evaluations, a read-only view of the record, and the web server. It starts
 * whether or not the score server answers: browsers see "reconnecting" until the broker is there.
 */
public final class FerForgeGateway implements AutoCloseable {

    /** Longest wait for the score server's answer to one web request. */
    static final Duration CALL_LIMIT = Duration.ofSeconds(5);
    private static final int ANCHOR_SECONDS = 120;

    private final GatewayServer web;
    private final ScheduledExecutorService background = Executors.newScheduledThreadPool(2, Thread.ofPlatform().daemon().factory());
    private final java.util.List<EventSubscriber> subscribers = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final GatewayConfig config;
    private final LongSupplier nanos;

    FerForgeGateway(GatewayConfig config) throws Exception {
        SerialFilters.installJvmFilter(); // answers over RMI are serialized objects (threat model T1)
        this.config = config;
        this.nanos = System::nanoTime;
        ServerLink server = new ServerLink(() -> (ScoreService) lookUp(config.serverHost(), config.registryPort(), ScoreService.JNDI_NAME),
                () -> (AiService) lookUp(config.serverHost(), config.registryPort(), AiService.JNDI_NAME), CALL_LIMIT, nanos);
        GatewaySpaces.Space main = space(SpaceIds.MAIN, config.record(), config.comments(), config.digests());
        // other spaces (tenants) open the first time a page asks for them: each in its own folder of the spaces folder
        GatewaySpaces spaces = new GatewaySpaces(main, config.spacesDir(), id -> {
            Path dir = config.spacesDir().orElseThrow().resolve(id);
            return space(id, dir.resolve("journal.jsonl"), dir.resolve("feedback.jsonl"), dir.resolve("digests.jsonl"));
        });
        GatewayApi api = new GatewayApi(spaces, server, config.cors(), nanos);
        web = new GatewayServer(config.bindHost(), config.port(), api, id -> spaces.get(id).map(GatewaySpaces.Space::hub),
                config.cors(), config.trustedProxies(), config.webDir());
    }

    /** One space's view, feed, hub and anchors; its ranking topic is followed from now on. */
    private GatewaySpaces.Space space(String id, Path record, Path comments, Path digests) {
        RankingFeed feed = new RankingFeed();
        LiveHub hub = new LiveHub(feed, nanos);
        RecordView view = new RecordView(record, comments, digests, nanos);
        Supplier<Map<String, Object>> anchors = AnchorStatus::off;
        if (config.anchors().isPresent()) {
            GatewayConfig.AnchorSource source = config.anchors().get();
            AnchorStatus status = new AnchorStatus(MirrorNode.testnet(),
                    new GatewayConfig.AnchorSource(source.topic(), SpaceIds.eventName(source.event(), id)), view);
            background.scheduleWithFixedDelay(status::refresh, 0, ANCHOR_SECONDS, TimeUnit.SECONDS);
            anchors = status::current;
        }
        // on a thread of its own: the reconnecting transport waits there until the broker answers
        String brokerUrl = BrokerUrls.reconnecting(config.serverHost(), config.brokerPort());
        background.execute(() -> subscribe(brokerUrl, Topics.ranking(id), feed, hub));
        return new GatewaySpaces.Space(id, feed, view, anchors, hub);
    }

    private void subscribe(String brokerUrl, String topic, RankingFeed feed, LiveHub hub) {
        try {
            subscribers.add(new EventSubscriber(brokerUrl, topic, json -> feed.accept(json).ifPresent(hub::publish),
                    new EventSubscriber.ConnectionWatcher() {
                        @Override
                        public void interrupted() {
                            hub.status(false);
                        }

                        @Override
                        public void resumed() {
                            hub.status(true);
                        }
                    }));
            hub.status(true);
        } catch (Exception e) {
            System.err.println("the ranking subscription could not start: " + e.getClass().getSimpleName());
            if (!background.isShutdown()) {
                background.schedule(() -> subscribe(brokerUrl, topic, feed, hub), 5, TimeUnit.SECONDS);
            }
        }
    }

    private static Object lookUp(String host, int port, String name) throws Exception {
        Hashtable<String, String> env = new Hashtable<>();
        env.put(Context.INITIAL_CONTEXT_FACTORY, "com.sun.jndi.rmi.registry.RegistryContextFactory");
        env.put(Context.PROVIDER_URL, "rmi://" + host + ":" + port);
        Context context = new InitialContext(env);
        try {
            return context.lookup(name);
        } finally {
            context.close();
        }
    }

    int port() {
        return web.port();
    }

    @Override
    public void close() throws Exception {
        background.shutdownNow();
        web.close();
        for (EventSubscriber subscriber : subscribers) {
            subscriber.close();
        }
    }

    public static void main(String[] args) throws Exception {
        // ends a call that got no answer, so a hung server does not keep its places taken (JDK property)
        System.setProperty("sun.rmi.transport.tcp.responseTimeout", String.valueOf(CALL_LIMIT.toMillis()));
        FerForgeGateway gateway = new FerForgeGateway(GatewayConfig.fromEnvironment(System.getenv()));
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                gateway.close();
            } catch (Exception ignored) {
                // shutting down anyway
            }
        }));
        System.out.println("Fer forge gateway ready: port " + gateway.port());
        Thread.currentThread().join();
    }
}
