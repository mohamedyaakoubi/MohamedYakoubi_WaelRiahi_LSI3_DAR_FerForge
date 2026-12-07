package tn.fss.ferforge.gateway;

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
    private final LiveHub hub;
    private volatile EventSubscriber subscriber;

    FerForgeGateway(GatewayConfig config) throws Exception {
        SerialFilters.installJvmFilter(); // answers over RMI are serialized objects (threat model T1)
        LongSupplier nanos = System::nanoTime;
        RankingFeed feed = new RankingFeed();
        hub = new LiveHub(feed, nanos);
        RecordView record = new RecordView(config.record(), config.comments(), config.digests(), nanos);
        ServerLink server = new ServerLink(() -> (ScoreService) lookUp(config.serverHost(), config.registryPort(), ScoreService.JNDI_NAME),
                () -> (AiService) lookUp(config.serverHost(), config.registryPort(), AiService.JNDI_NAME), CALL_LIMIT, nanos);
        Supplier<Map<String, Object>> anchors = AnchorStatus::off;
        if (config.anchors().isPresent()) {
            AnchorStatus status = new AnchorStatus(MirrorNode.testnet(), config.anchors().get(), record);
            background.scheduleWithFixedDelay(status::refresh, 0, ANCHOR_SECONDS, TimeUnit.SECONDS);
            anchors = status::current;
        }
        GatewayApi api = new GatewayApi(feed, record, server, config.cors(), anchors, nanos);
        web = new GatewayServer(config.bindHost(), config.port(), api, hub, config.cors(), config.trustedProxies(), config.webDir());
        // on a thread of its own: the reconnecting transport waits here until the broker answers
        background.execute(() -> subscribe(BrokerUrls.reconnecting(config.serverHost(), config.brokerPort()), feed));
    }

    private void subscribe(String brokerUrl, RankingFeed feed) {
        try {
            subscriber = new EventSubscriber(brokerUrl, Topics.RANKING, json -> feed.accept(json).ifPresent(hub::publish),
                    new EventSubscriber.ConnectionWatcher() {
                        @Override
                        public void interrupted() {
                            hub.status(false);
                        }

                        @Override
                        public void resumed() {
                            hub.status(true);
                        }
                    });
            hub.status(true);
        } catch (Exception e) {
            System.err.println("the ranking subscription could not start: " + e.getClass().getSimpleName());
            if (!background.isShutdown()) {
                background.schedule(() -> subscribe(brokerUrl, feed), 5, TimeUnit.SECONDS);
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
        if (subscriber != null) {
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
