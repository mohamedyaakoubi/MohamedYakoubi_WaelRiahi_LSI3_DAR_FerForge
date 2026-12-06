package tn.fss.ferforge.server;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import org.apache.activemq.broker.BrokerPlugin;
import org.apache.activemq.broker.BrokerService;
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
 */
final class BrokerSetup {

    /** The user of the server's own publisher. */
    static final String PUBLISHER = "ferforge-server";

    private static final String PUBLISHERS = "publishers";
    private static final String ANONYMOUS = "anonymous";
    private static final SecureRandom RANDOM = new SecureRandom();

    private BrokerSetup() {}

    /** A new publisher password: 256 random bits, never written anywhere. */
    static String newPassword() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** The ranking and the presence topics keep their last message for each new subscriber. */
    static PolicyMap catchUpPolicy() {
        PolicyMap policies = new PolicyMap();
        policies.setPolicyEntries(List.of(keepsLastMessage(Topics.RANKING), keepsLastMessage(Topics.PRESENCE)));
        return policies;
    }

    private static PolicyEntry keepsLastMessage(String topic) {
        PolicyEntry entry = new PolicyEntry();
        entry.setTopic(topic);
        entry.setSubscriptionRecoveryPolicy(new LastImageSubscriptionRecoveryPolicy());
        entry.setAlwaysRetroactive(true);
        return entry;
    }

    static BrokerService broker(String name, String publisherPassword) {
        BrokerService broker = new BrokerService();
        broker.setBrokerName(name);
        broker.setPersistent(false);
        broker.setUseJmx(false);
        broker.setDestinationPolicy(catchUpPolicy());
        broker.setDestinations(new ActiveMQDestination[] {new ActiveMQTopic(Topics.RANKING), new ActiveMQTopic(Topics.PRESENCE)});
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
            AuthorizationEntry events = new AuthorizationEntry();
            events.setTopic("ferforge.>");
            events.setRead(PUBLISHERS + "," + ANONYMOUS);
            events.setWrite(PUBLISHERS);
            events.setAdmin(PUBLISHERS);
            AuthorizationEntry advisories = new AuthorizationEntry();
            advisories.setTopic("ActiveMQ.Advisory.>");
            advisories.setRead(PUBLISHERS + "," + ANONYMOUS);
            advisories.setWrite(PUBLISHERS + "," + ANONYMOUS);
            advisories.setAdmin(PUBLISHERS + "," + ANONYMOUS);
            List<DestinationMapEntry> entries = List.of(events, advisories);
            return new DefaultAuthorizationMap(entries);
        } catch (Exception e) {
            throw new IllegalStateException("the broker's access rules could not be built", e);
        }
    }
}
