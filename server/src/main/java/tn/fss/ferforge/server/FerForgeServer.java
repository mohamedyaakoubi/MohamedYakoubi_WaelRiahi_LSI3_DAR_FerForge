package tn.fss.ferforge.server;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.security.KeyPair;
import java.time.Duration;
import java.time.Instant;
import java.util.Hashtable;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import javax.naming.Context;
import javax.naming.InitialContext;
import org.apache.activemq.broker.BrokerService;
import tn.fss.ferforge.common.crypto.Fingerprints;
import tn.fss.ferforge.common.rmi.AiService;
import tn.fss.ferforge.common.rmi.OrganizerService;
import tn.fss.ferforge.common.rmi.ScoreService;
import tn.fss.ferforge.common.security.SerialFilters;
import tn.fss.ferforge.messaging.EventPublisher;
import tn.fss.ferforge.messaging.Topics;
import tn.fss.ferforge.server.ai.AiHelpers;
import tn.fss.ferforge.server.ai.AiSettings;
import tn.fss.ferforge.server.ai.CommentChecks;
import tn.fss.ferforge.server.ai.DigestService;
import tn.fss.ferforge.server.ai.GeminiModelClient;
import tn.fss.ferforge.server.ai.Ledger;
import tn.fss.ferforge.server.ai.MeteredModel;
import tn.fss.ferforge.server.ai.SummaryService;
import tn.fss.ferforge.server.anchor.AnchorWorker;
import tn.fss.ferforge.server.anchor.HederaAnchorSender;
import tn.fss.ferforge.server.core.Clock;
import tn.fss.ferforge.server.core.DigestBook;
import tn.fss.ferforge.server.core.Engine;
import tn.fss.ferforge.server.core.FeedbackStore;
import tn.fss.ferforge.server.core.Journal;
import tn.fss.ferforge.server.core.ServerKeys;
import tn.fss.ferforge.server.fairness.FairnessService;
import tn.fss.ferforge.server.offsite.JdbcOffsiteStore;
import tn.fss.ferforge.server.offsite.OffsiteCopy;
import tn.fss.ferforge.server.presence.PresenceService;
import tn.fss.ferforge.server.rmi.AiServiceImpl;
import tn.fss.ferforge.server.rmi.OrganizerServiceImpl;
import tn.fss.ferforge.server.rmi.ScoreServiceImpl;

/**
 * Starts the score server: an embedded ActiveMQ broker (as in the course's TP7), the record and the
 * feedback store, the RMI registry, and three remote services bound under their JNDI names: the
 * judges' one, the organizer's one (threat model T15) and the judges' optional AI helper. The deserialization allow-list is in place
 * before any network code runs (threat model T1).
 *
 * <p>This class only wires the parts together. Its rules live in the classes it starts, which have
 * their own unit tests; the wiring itself is tested end to end by {@code WalkingSkeletonTest}.
 */
public final class FerForgeServer implements AutoCloseable {

    private final BrokerService broker;
    private final EventPublisher publisher;
    private final Journal journal;
    private final FeedbackStore feedback;
    private final DigestBook digestBook;
    private final Registry registry;
    private final ScoreServiceImpl scoreService;
    private final OrganizerServiceImpl organizerService;
    private final AiServiceImpl aiService;
    private final ExecutorService aiWorkers;
    private final PresenceService presence;
    private final OffsiteCopy offsite; // null when the copy is off
    private final AnchorWorker anchors; // null when anchoring is off
    private final String brokerUrl;
    private final int registryPort;

    private FerForgeServer(BrokerService broker, EventPublisher publisher, Journal journal, FeedbackStore feedback, DigestBook digestBook,
                           Registry registry, ScoreServiceImpl scoreService, OrganizerServiceImpl organizerService,
                           AiServiceImpl aiService, ExecutorService aiWorkers, PresenceService presence, OffsiteCopy offsite, AnchorWorker anchors, String brokerUrl, int registryPort) {
        this.broker = broker;
        this.publisher = publisher;
        this.journal = journal;
        this.feedback = feedback;
        this.digestBook = digestBook;
        this.registry = registry;
        this.scoreService = scoreService;
        this.organizerService = organizerService;
        this.aiService = aiService;
        this.aiWorkers = aiWorkers;
        this.presence = presence;
        this.offsite = offsite;
        this.anchors = anchors;
        this.brokerUrl = brokerUrl;
        this.registryPort = registryPort;
    }

    public static FerForgeServer start(ServerConfig config, Clock clock) throws Exception {
        SerialFilters.installJvmFilter();
        Files.createDirectories(config.dataDir());

        String publisherPassword = BrokerSetup.newPassword(); // only the server may publish (threat model T77)
        BrokerService broker = BrokerSetup.broker("ferforge", publisherPassword);
        String brokerUrl = broker.addConnector(config.brokerBind()).getPublishableConnectString();
        broker.start();
        broker.waitUntilStarted();

        EventPublisher publisher = new EventPublisher(brokerUrl, BrokerSetup.PUBLISHER, publisherPassword);
        Journal journal = Journal.open(config.dataDir().resolve("journal.jsonl"));
        FeedbackStore feedback = FeedbackStore.open(config.dataDir().resolve("feedback.jsonl"));
        KeyPair serverKeys = ServerKeys.loadOrCreate(config.dataDir());
        // approved feedback digests, kept apart from the record like the comments (design F14 b)
        DigestBook digestBook = DigestBook.open(config.dataDir().resolve("digests.jsonl"));
        Engine engine = new Engine(journal, feedback, digestBook, clock, serverKeys, config.organizerCodeHash(), event -> {
            try {
                publisher.publish(Topics.RANKING, event.toJson());
            } catch (Exception e) {
                throw new IllegalStateException("publish failed", e);
            }
        });
        engine.publishCurrentRanking(); // the broker restarted with the server: screens catch up from this (ADR 0013)
        PresenceService presence = PresenceService.start(config.presenceAddress(), engine::publicKeyOf, engine::judgeIds, clock,
                Duration.ofSeconds(2), event -> {
                    try {
                        publisher.publish(Topics.PRESENCE, event.toJson());
                    } catch (Exception e) {
                        throw new IllegalStateException("publish failed", e);
                    }
                });
        // the off-site copy runs after the receipts, on its own thread (N3, threat model T47)
        OffsiteCopy offsite = config.offsite().map(o -> OffsiteCopy.start(journal, feedback, new JdbcOffsiteStore(o))).orElse(null);
        // anchors on the Hedera testnet, also after the receipts (F11, threat model T50, T52)
        AnchorWorker anchors = config.anchor().map(a -> AnchorWorker.start(journal, a.event(),
                HederaAnchorSender.testnet(a.operatorId(), a.operatorKey(), a.topic(), a.submitKey()))).orElse(null);
        ScoreServiceImpl scoreService = new ScoreServiceImpl(config.objectPort(), engine);
        AiHelpers helpers = config.ai().isEmpty() ? null : aiHelpers(config.ai().get(), config.dataDir());
        FairnessService fairness = config.bridge().map(b -> FairnessService.through(b, journal, engine)).orElseGet(FairnessService::off);
        OrganizerServiceImpl organizerService = new OrganizerServiceImpl(config.objectPort(), engine, fairness,
                helpers == null ? DigestService.off() : DigestService.through(helpers, engine),
                helpers == null ? SummaryService.off() : SummaryService.through(helpers, fairness::lastReport));
        // a few checks at a time and a short queue: beyond it the helper says it is busy (threat model T70)
        ExecutorService aiWorkers = new ThreadPoolExecutor(8, 8, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(32),
                Thread.ofPlatform().name("ai-", 0).daemon().factory());
        AiServiceImpl aiService = new AiServiceImpl(config.objectPort(),
                new CommentChecks(engine::roundView, engine::publicKeyOf, helpers, aiWorkers));

        Registry registry = LocateRegistry.createRegistry(config.registryPort());
        int registryPort = config.registryPort();
        Context context = jndi(registryPort);
        context.rebind(ScoreService.JNDI_NAME, scoreService);
        context.rebind(OrganizerService.JNDI_NAME, organizerService);
        context.rebind(AiService.JNDI_NAME, aiService);
        context.close();

        System.out.printf("Fer forge server ready: RMI registry port %d, service port %d, broker %s, presence port %d, "
                        + "record has %d entries, off-site copy %s, anchors %s, fairness %s, AI helpers %s, server key fingerprint %s%n",
                registryPort, config.objectPort(), brokerUrl, presence.port(), journal.size(),
                config.offsite().map(o -> "on (event " + o.event() + ")").orElse("off"),
                config.anchor().map(a -> "on (testnet topic " + a.topic() + ")").orElse("off"),
                config.bridge().map(b -> "on (bridge " + b.getHostString() + ":" + b.getPort() + ")").orElse("off"),
                config.ai().map(a -> "on (cap $" + a.caps().totalUsd() + ")").orElse("off"),
                Fingerprints.sha256Hex(serverKeys.getPublic().getEncoded()).substring(0, 16));
        return new FerForgeServer(broker, publisher, journal, feedback, digestBook, registry, scoreService, organizerService,
                aiService, aiWorkers, presence, offsite, anchors, brokerUrl, registryPort);
    }

    /** The model behind its meter; the ledger of past costs is in the data folder, so a restart keeps the caps. */
    private static AiHelpers aiHelpers(AiSettings ai, Path dataDir) throws IOException {
        return new AiHelpers(new MeteredModel(GeminiModelClient.onGoogleCloud(ai.project()),
                Ledger.open(dataDir.resolve("ai-costs.jsonl")), ai.caps(), Instant::now));
    }

    /** JNDI over the RMI registry, as in the course's TP5. */
    public static Context jndi(int registryPort) throws Exception {
        return jndi("localhost", registryPort);
    }

    public static Context jndi(String host, int registryPort) throws Exception {
        Hashtable<String, String> env = new Hashtable<>();
        env.put(Context.INITIAL_CONTEXT_FACTORY, "com.sun.jndi.rmi.registry.RegistryContextFactory");
        env.put(Context.PROVIDER_URL, "rmi://" + host + ":" + registryPort);
        return new InitialContext(env);
    }

    public String brokerUrl() {
        return brokerUrl;
    }

    public int registryPort() {
        return registryPort;
    }

    @Override
    public void close() throws Exception {
        if (offsite != null) {
            offsite.close();
        }
        if (anchors != null) {
            anchors.close();
        }
        presence.close();
        UnicastRemoteObject.unexportObject(scoreService, true);
        UnicastRemoteObject.unexportObject(organizerService, true);
        UnicastRemoteObject.unexportObject(aiService, true);
        aiWorkers.shutdown(); // takes no new check; nobody waits for the ones at work
        UnicastRemoteObject.unexportObject(registry, true);
        publisher.close();
        journal.close();
        feedback.close();
        digestBook.close();
        broker.stop();
        broker.waitUntilStopped();
    }

    public static void main(String[] args) throws Exception {
        SerialFilters.installJvmFilter();
        // Stubs carry the address clients must call back; on the cloud machine that is its private
        // network address, so RMI never advertises a public one.
        String rmiHost = System.getenv("FERFORGE_RMI_HOSTNAME");
        if (rmiHost != null && !rmiHost.isBlank()) {
            System.setProperty("java.rmi.server.hostname", rmiHost.trim());
        }
        FerForgeServer server = start(ServerConfig.fromEnvironment(System.getenv()), Clock.SYSTEM);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                server.close();
            } catch (Exception ignored) {
                // shutting down anyway
            }
        }));
        Thread.currentThread().join();
    }
}
