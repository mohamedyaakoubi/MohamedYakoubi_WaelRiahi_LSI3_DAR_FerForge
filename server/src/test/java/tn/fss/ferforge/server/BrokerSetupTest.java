package tn.fss.ferforge.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.jms.Connection;
import jakarta.jms.JMSException;
import jakarta.jms.MessageConsumer;
import jakarta.jms.Session;
import jakarta.jms.TextMessage;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.activemq.ActiveMQConnectionFactory;
import org.apache.activemq.broker.BrokerService;
import org.apache.activemq.broker.region.policy.ConstantPendingMessageLimitStrategy;
import org.apache.activemq.broker.region.policy.LastImageSubscriptionRecoveryPolicy;
import org.apache.activemq.broker.region.policy.PolicyEntry;
import org.apache.activemq.command.ActiveMQTopic;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.messaging.EventPublisher;
import tn.fss.ferforge.messaging.RankingEvent;
import tn.fss.ferforge.messaging.Topics;

/** Design section 6, ADR 0013, threat model T77 and T86: the embedded broker's settings, limits and who may write to it. */
class BrokerSetupTest {

    private static final String PASSWORD = BrokerSetup.newPassword();

    @TempDir
    Path temp;

    @Test
    void theBrokerHasItsNameNoMessageStoreAndNoJmx() {
        BrokerService broker = BrokerSetup.broker("ferforge", PASSWORD);
        assertEquals("ferforge", broker.getBrokerName(), "the name in the server's log lines");
        assertFalse(broker.isPersistent(), "live views need the latest state only; the record is the store");
        assertFalse(broker.isUseJmx(), "no management port to protect");
    }

    @Test
    void theRankingTopicKeepsItsLastMessageForEveryNewSubscriber() {
        PolicyEntry ranking = BrokerSetup.catchUpPolicy().getEntryFor(new ActiveMQTopic(Topics.RANKING));
        assertTrue(ranking.getSubscriptionRecoveryPolicy() instanceof LastImageSubscriptionRecoveryPolicy);
        assertTrue(ranking.isAlwaysRetroactive());
    }

    @Test
    void aSpacesRankingTopicKeepsItsLastMessageToo() {
        PolicyEntry ranking = BrokerSetup.catchUpPolicy().getEntryFor(new ActiveMQTopic(Topics.ranking("dar-class")));
        assertTrue(ranking.getSubscriptionRecoveryPolicy() instanceof LastImageSubscriptionRecoveryPolicy);
        assertTrue(ranking.isAlwaysRetroactive());
    }

    /** T117: who is here is the organizer's alone; an anonymous reader on the private network gets rankings only. */
    @Test
    void anAnonymousReaderGetsTheRankingsAndNothingElse() throws Exception {
        BrokerService broker = started();
        try (EventPublisher server = new EventPublisher(url(broker), BrokerSetup.PUBLISHER, PASSWORD)) {
            server.publish(Topics.ranking("dar-class"), "{\"from\":\"server\"}");
            Connection anonymous = new ActiveMQConnectionFactory(url(broker)).createConnection();
            try {
                anonymous.start();
                Session session = anonymous.createSession(false, Session.AUTO_ACKNOWLEDGE);
                MessageConsumer screen = session.createConsumer(session.createTopic(Topics.ranking("dar-class")));
                assertEquals("{\"from\":\"server\"}", ((TextMessage) screen.receive(5_000)).getText());
                for (String topic : new String[] {Topics.PRESENCE, Topics.presence("dar-class"), "ferforge.other"}) {
                    assertThrows(JMSException.class, () -> session.createConsumer(session.createTopic(topic)),
                            "an anonymous connection may not read " + topic);
                }
            } finally {
                anonymous.close();
            }
        } finally {
            broker.stop();
        }
    }

    @Test
    void eachStartMakesANewLongRandomPassword() {
        String first = BrokerSetup.newPassword();
        String second = BrokerSetup.newPassword();
        assertNotEquals(first, second);
        byte[] bits = java.util.Base64.getUrlDecoder().decode(first);
        assertEquals(32, bits.length, "256 random bits");
        assertFalse(java.util.Arrays.equals(new byte[32], bits), "not left empty");
    }

    private static BrokerService started() throws Exception {
        BrokerService broker = BrokerSetup.broker("t77-" + System.nanoTime(), PASSWORD);
        broker.addConnector("tcp://127.0.0.1:0");
        broker.start();
        broker.waitUntilStarted();
        return broker;
    }

    private static String url(BrokerService broker) throws Exception {
        return broker.getTransportConnectors().get(0).getPublishableConnectString();
    }

    @Test
    void onlyTheServerMayPublishAndAnyoneMayRead() throws Exception {
        BrokerService broker = started();
        try (EventPublisher server = new EventPublisher(url(broker), BrokerSetup.PUBLISHER, PASSWORD)) {
            server.publish(Topics.RANKING, "{\"from\":\"server\"}");
            Connection anonymous = new ActiveMQConnectionFactory(url(broker)).createConnection();
            try {
                anonymous.start();
                Session session = anonymous.createSession(false, Session.AUTO_ACKNOWLEDGE);
                MessageConsumer screen = session.createConsumer(session.createTopic(Topics.RANKING));
                TextMessage kept = (TextMessage) screen.receive(5_000);
                assertEquals("{\"from\":\"server\"}", kept.getText(), "an anonymous screen reads and catches up");
                for (String topic : new String[] {Topics.RANKING, Topics.PRESENCE, "ferforge.other"}) {
                    assertThrows(JMSException.class,
                            () -> session.createProducer(session.createTopic(topic)).send(session.createTextMessage("{\"forged\":true}")),
                            "an anonymous connection may not publish on " + topic);
                }
                assertThrows(JMSException.class,
                        () -> session.createProducer(session.createQueue("any.queue")).send(session.createTextMessage("x")));
                assertEquals(null, screen.receive(500), "no forged ranking reached the screen");
            } finally {
                anonymous.close();
            }
        } finally {
            broker.stop();
        }
    }

    @Test
    void aWrongPasswordOrAnotherUserIsRefused() throws Exception {
        BrokerService broker = started();
        try {
            assertThrows(JMSException.class, () -> new EventPublisher(url(broker), BrokerSetup.PUBLISHER, "guess").close());
            assertThrows(JMSException.class, () -> new EventPublisher(url(broker), "admin", "admin").close());
        } finally {
            broker.stop();
        }
    }

    @Test
    void memoryAndTemporaryStoreHaveFixedLimitsAndTheTemporaryStoreIsInTheGivenFolder() throws Exception {
        BrokerService broker = BrokerSetup.broker("ferforge", PASSWORD, temp, BrokerSetup.MEMORY_LIMIT_BYTES);
        assertEquals(BrokerSetup.MEMORY_LIMIT_BYTES, broker.getSystemUsage().getMemoryUsage().getLimit());
        assertEquals(BrokerSetup.TEMP_LIMIT_BYTES, broker.getSystemUsage().getTempUsage().getLimit());
        assertEquals(temp.toFile().getAbsoluteFile(), broker.getTmpDataDirectory().getAbsoluteFile(),
                "the only place the broker writes: /tmp in the read-only container");
        assertTrue(BrokerSetup.TEMP_LIMIT_BYTES <= 64L * 1024 * 1024, "fits the container's in-memory /tmp");
    }

    @Test
    void everyTopicKeepsAtMostAFewPendingMessagesPerSubscriber() {
        for (String topic : List.of(Topics.RANKING, Topics.PRESENCE, "any.other.topic")) {
            PolicyEntry entry = BrokerSetup.catchUpPolicy().getEntryFor(new ActiveMQTopic(topic));
            assertTrue(entry.getPendingMessageLimitStrategy() instanceof ConstantPendingMessageLimitStrategy, topic);
            assertEquals(BrokerSetup.PENDING_PER_SUBSCRIBER,
                    ((ConstantPendingMessageLimitStrategy) entry.getPendingMessageLimitStrategy()).getLimit(), topic);
        }
    }

    /**
     * T86: a screen that stops reading must never hold up the publisher, which sits on the scoring
     * path. The broker gets a tiny memory limit so that, without the per-subscriber limit, it fills
     * after a few hundred messages and ActiveMQ's flow control blocks the publisher for good.
     */
    @Test
    void aStuckSubscriberNeverHoldsUpThePublisher() throws Exception {
        BrokerService broker = BrokerSetup.broker("stuck-test", PASSWORD, temp, 512 * 1024);
        String url = broker.addConnector("tcp://127.0.0.1:0").getPublishableConnectString();
        broker.start();
        broker.waitUntilStarted();
        CountDownLatch never = new CountDownLatch(1);
        AtomicInteger seen = new AtomicInteger();
        Connection stuck = new ActiveMQConnectionFactory(url + "?jms.prefetchPolicy.topicPrefetch=1").createConnection();
        try (EventPublisher publisher = new EventPublisher(url, BrokerSetup.PUBLISHER, PASSWORD)) {
            Session session = stuck.createSession(false, Session.AUTO_ACKNOWLEDGE);
            session.createConsumer(session.createTopic(Topics.RANKING)).setMessageListener(message -> {
                seen.incrementAndGet();
                try {
                    never.await(); // a screen that froze while handling its first message
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            stuck.start();
            String padding = "x".repeat(1000);
            assertTimeoutPreemptively(Duration.ofSeconds(30), () -> {
                for (int i = 1; i <= 5_000; i++) {
                    publisher.publish(Topics.RANKING, new RankingEvent(i, "R1", 300,
                            List.of(new RankingEvent.Row("team-a", padding, i, 1))).toJson());
                }
            }, "5,000 publishes must finish while one subscriber reads nothing");
            assertTrue(seen.get() >= 1, "the stuck subscriber did receive a message");
        } finally {
            never.countDown();
            stuck.close();
            broker.stop();
            broker.waitUntilStopped();
        }
    }
}
