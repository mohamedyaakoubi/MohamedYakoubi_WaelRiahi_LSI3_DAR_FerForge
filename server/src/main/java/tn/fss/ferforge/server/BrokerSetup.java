package tn.fss.ferforge.server;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import org.apache.activemq.broker.BrokerPlugin;
import org.apache.activemq.broker.BrokerService;
import org.apache.activemq.broker.region.policy.ConstantPendingMessageLimitStrategy;
import org.apache.activemq.broker.region.policy.LastImageSubscriptionRecoveryPolicy;
import org.apache.activemq.broker.region.policy.PolicyEntry;
import org.apache.activemq.broker.region.policy.PolicyMap;
import org.apache.activemq.command.ActiveMQDestination;
import org.apache.activemq.command.ActiveMQTopic;
import org.apache.activemq.filter.DestinationMapEntry;
import org.apache.activemq.security.AuthenticationUser;
import org.apache.activemq.security.AuthorizationEntry;
import org.apache.activemq.security.AuthorizationPlugin;
import org.apache.activemq.security.DefaultAuthorizationMap;
import org.apache.activemq.security.SimpleAuthenticationPlugin;
import tn.fss.ferforge.messaging.Topics;

/**
 * The embedded broker (design section 6, ADR 0013): no message store and no JMX, and a ranking
 * topic that keeps its last message and hands it to each new subscriber, so a screen that starts
 * or reconnects shows the current ranking at once. ActiveMQ replays the recovery policy's messages
 * to a new subscriber when the topic is always retroactive, so screens need no special option.
 *
 * <p>Only the server may publish (threat model T77): its publisher logs in as {@link #PUBLISHER}
 * with a password made at random at each start and kept in memory. Every other connection is
 * anonymous and may only read the event topics. The event topics are created with the broker, so a
 * reader never needs the right to create one. ActiveMQ's advisory topics stay open to everyone,
 * because its clients use them.
 *
 * <p>Limits (threat model T86): the broker's memory and its temporary store have fixed sizes, and
 * each topic subscriber keeps at most {@value #PENDING_PER_SUBSCRIBER} unsent messages, after which
 * the oldest are dropped for that subscriber alone. The publisher sits on the scoring path, so a
 * screen that stops reading must never make the broker hold it up; every ranking carries the whole
 * ranking, so a dropped one loses nothing.
 */
final class BrokerSetup {

    /** The user of the server's own publisher. */
    static final String PUBLISHER = "ferforge-server";

    private static final String PUBLISHERS = "publishers";
    private static final String ANONYMOUS = "anonymous";
    private static final SecureRandom RANDOM = new SecureRandom();

    /** Messages waiting in the broker, all topics together. */
    static final long MEMORY_LIMIT_BYTES = 64L * 1024 * 1024;

    /** The temporary store (used only when memory is full); it lives in the container's in-memory /tmp. */
    static final long TEMP_LIMIT_BYTES = 32L * 1024 * 1024;

    /** Unsent messages kept for one subscriber that reads too slowly. */
    static final int PENDING_PER_SUBSCRIBER = 16;

    private BrokerSetup() {}

    /** A new publisher password: 256 random bits, never written anywhere. */
    static String newPassword() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** Every topic limits a slow subscriber's backlog; the ranking and presence topics also keep their last message. */
    static PolicyMap catchUpPolicy() {
        PolicyMap policies = new PolicyMap();
        // each space (tenant) has its own pair of topics, under the main space's names (Topics.ranking(space))
        policies.setPolicyEntries(List.of(keepsLastMessage(Topics.RANKING), keepsLastMessage(Topics.RANKING + ".>")));
        PolicyEntry others = new PolicyEntry();
        others.setTopic(">");
        limitsBacklog(others);
        policies.setDefaultEntry(others);
        return policies;
    }

    private static PolicyEntry keepsLastMessage(String topic) {
        PolicyEntry entry = new PolicyEntry();
        entry.setTopic(topic);
        entry.setSubscriptionRecoveryPolicy(new LastImageSubscriptionRecoveryPolicy());
        entry.setAlwaysRetroactive(true);
        limitsBacklog(entry);
        return entry;
    }

    private static void limitsBacklog(PolicyEntry entry) {
        ConstantPendingMessageLimitStrategy limit = new ConstantPendingMessageLimitStrategy();
        limit.setLimit(PENDING_PER_SUBSCRIBER);
        entry.setPendingMessageLimitStrategy(limit);
    }

    /** The server's broker, with its temporary store under the JVM's temporary folder. */
    static BrokerService broker(String name, String publisherPassword) {
        return broker(name, publisherPassword, Path.of(System.getProperty("java.io.tmpdir"), "ferforge-broker"), MEMORY_LIMIT_BYTES);
    }

    static BrokerService broker(String name, String publisherPassword, Path tempDir, long memoryBytes) {
        BrokerService broker = new BrokerService();
        broker.setBrokerName(name);
        broker.setPersistent(false);
        broker.setUseJmx(false);
        broker.setDataDirectoryFile(tempDir.toFile());
        broker.setTmpDataDirectory(tempDir.toFile());
        broker.getSystemUsage().getMemoryUsage().setLimit(memoryBytes);
        broker.getSystemUsage().getTempUsage().setLimit(TEMP_LIMIT_BYTES);
        broker.setDestinationPolicy(catchUpPolicy());
        broker.setDestinations(new ActiveMQDestination[] {new ActiveMQTopic(Topics.RANKING)});
        broker.setPlugins(new BrokerPlugin[] {authentication(publisherPassword), new AuthorizationPlugin(authorization())});
        return broker;
    }

    private static SimpleAuthenticationPlugin authentication(String publisherPassword) {
        SimpleAuthenticationPlugin plugin = new SimpleAuthenticationPlugin(
                List.of(new AuthenticationUser(PUBLISHER, publisherPassword, PUBLISHERS)));
        plugin.setAnonymousAccessAllowed(true);
        plugin.setAnonymousUser(ANONYMOUS);
        plugin.setAnonymousGroup(ANONYMOUS);
        return plugin;
    }

    private static DefaultAuthorizationMap authorization() {
        try {
            // only the rankings are public; any other ferforge topic is the server's alone (threat model T117)
            AuthorizationEntry events = new AuthorizationEntry();
            events.setTopic("ferforge.>");
            events.setRead(PUBLISHERS);
            events.setWrite(PUBLISHERS);
            events.setAdmin(PUBLISHERS);
            AuthorizationEntry rankings = new AuthorizationEntry();
            rankings.setTopic(Topics.RANKING);
            rankings.setRead(PUBLISHERS + "," + ANONYMOUS);
            rankings.setWrite(PUBLISHERS);
            rankings.setAdmin(PUBLISHERS);
            AuthorizationEntry spaceRankings = new AuthorizationEntry();
            spaceRankings.setTopic(Topics.RANKING + ".>");
            spaceRankings.setRead(PUBLISHERS + "," + ANONYMOUS);
            spaceRankings.setWrite(PUBLISHERS);
            spaceRankings.setAdmin(PUBLISHERS);
            AuthorizationEntry advisories = new AuthorizationEntry();
            advisories.setTopic("ActiveMQ.Advisory.>");
            advisories.setRead(PUBLISHERS + "," + ANONYMOUS);
            advisories.setWrite(PUBLISHERS + "," + ANONYMOUS);
            advisories.setAdmin(PUBLISHERS + "," + ANONYMOUS);
            List<DestinationMapEntry> entries = List.of(events, rankings, spaceRankings, advisories);
            return new DefaultAuthorizationMap(entries);
        } catch (Exception e) {
            throw new IllegalStateException("the broker's access rules could not be built", e);
        }
    }
}
