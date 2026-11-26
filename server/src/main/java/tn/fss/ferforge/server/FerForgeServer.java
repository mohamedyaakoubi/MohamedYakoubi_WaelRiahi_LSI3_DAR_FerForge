package tn.fss.ferforge.server;

import java.nio.file.Files;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.security.KeyPair;
import java.util.Hashtable;
import javax.naming.Context;
import javax.naming.InitialContext;
import org.apache.activemq.broker.BrokerService;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.crypto.Fingerprints;
import tn.fss.ferforge.common.rmi.ScoreService;
import tn.fss.ferforge.common.security.SerialFilters;
import tn.fss.ferforge.messaging.EventPublisher;
import tn.fss.ferforge.messaging.Topics;
import tn.fss.ferforge.server.core.Clock;
import tn.fss.ferforge.server.core.Journal;
import tn.fss.ferforge.server.core.JudgeRegistry;
import tn.fss.ferforge.server.core.Round;
import tn.fss.ferforge.server.core.Scoring;
import tn.fss.ferforge.server.core.ServerKeys;
import tn.fss.ferforge.server.rmi.ScoreServiceImpl;

/**
 * Starts the score server: an embedded ActiveMQ broker (as in the course's TP7), the record, the
 * RMI registry, and the score service bound under its JNDI name. The deserialization allow-list is
 * in place before any network code runs (threat model T1).
 *
 * <p>This class only wires the parts together. Its rules live in the classes it starts, which have
 * their own unit tests; the wiring itself is tested end to end by {@code WalkingSkeletonTest}.
 */
public final class FerForgeServer implements AutoCloseable {

    private final BrokerService broker;
    private final EventPublisher publisher;
    private final Journal journal;
    private final Registry registry;
    private final ScoreServiceImpl service;
    private final String brokerUrl;
    private final int registryPort;

    private FerForgeServer(BrokerService broker, EventPublisher publisher, Journal journal, Registry registry,
                           ScoreServiceImpl service, String brokerUrl, int registryPort) {
        this.broker = broker;
        this.publisher = publisher;
        this.journal = journal;
        this.registry = registry;
        this.service = service;
        this.brokerUrl = brokerUrl;
        this.registryPort = registryPort;
    }

    public static FerForgeServer start(ServerConfig config, Clock clock) throws Exception {
        SerialFilters.installJvmFilter();
        Files.createDirectories(config.dataDir());

        BrokerService broker = new BrokerService();
        broker.setBrokerName("ferforge");
        broker.setPersistent(false);
        broker.setUseJmx(false);
        String brokerUrl = broker.addConnector(config.brokerBind()).getPublishableConnectString();
        broker.start();
        broker.waitUntilStarted();

        EventPublisher publisher = new EventPublisher(brokerUrl);
        Journal journal = Journal.open(config.dataDir().resolve("journal.jsonl"));
        KeyPair serverKeys = ServerKeys.loadOrCreate(config.dataDir());
        Round round = Round.open(config.roundId(), config.teams(), config.roundSeconds(), clock);
        JudgeRegistry judges = new JudgeRegistry(config.enrollmentCodes());
        Scoring scoring = new Scoring(round, judges, journal, clock, serverKeys.getPrivate(), event -> {
            try {
                publisher.publish(Topics.RANKING, event.toJson());
            } catch (Exception e) {
                throw new IllegalStateException("publish failed", e);
            }
        });
        String serverPublic = Ed25519Keys.encodePublic(serverKeys.getPublic());
        ScoreServiceImpl service = new ScoreServiceImpl(config.objectPort(), round, judges, scoring, clock, serverPublic);

        Registry registry = LocateRegistry.createRegistry(config.registryPort());
        int registryPort = config.registryPort();
        Context context = jndi(registryPort);
        context.rebind(ScoreService.JNDI_NAME, service);
        context.close();

        System.out.printf("Fer forge server ready: RMI registry port %d, service port %d, broker %s, round %s (%d teams, %d s), "
                        + "record has %d entries, server key fingerprint %s%n",
                registryPort, config.objectPort(), brokerUrl, round.id(), round.teams().size(), config.roundSeconds(),
                journal.size(), Fingerprints.sha256Hex(serverKeys.getPublic().getEncoded()).substring(0, 16));
        return new FerForgeServer(broker, publisher, journal, registry, service, brokerUrl, registryPort);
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
        UnicastRemoteObject.unexportObject(service, true);
        UnicastRemoteObject.unexportObject(registry, true);
        publisher.close();
        journal.close();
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
