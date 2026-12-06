package tn.fss.ferforge.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.jms.Connection;
import jakarta.jms.JMSException;
import jakarta.jms.MessageConsumer;
import jakarta.jms.Session;
import jakarta.jms.TextMessage;
import org.apache.activemq.ActiveMQConnectionFactory;
import org.apache.activemq.broker.BrokerService;
import org.apache.activemq.broker.region.policy.LastImageSubscriptionRecoveryPolicy;
import org.apache.activemq.broker.region.policy.PolicyEntry;
import org.apache.activemq.command.ActiveMQTopic;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.messaging.EventPublisher;
import tn.fss.ferforge.messaging.Topics;

/** Design section 6, ADR 0013 and threat model T77: the embedded broker's settings and who may write to it. */
class BrokerSetupTest {

    private static final String PASSWORD = BrokerSetup.newPassword();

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
    void thePresenceTopicKeepsItsLastMessageForTheConsole() {
        PolicyEntry presence = BrokerSetup.catchUpPolicy().getEntryFor(new ActiveMQTopic(Topics.PRESENCE));
        assertTrue(presence.getSubscriptionRecoveryPolicy() instanceof LastImageSubscriptionRecoveryPolicy);
        assertTrue(presence.isAlwaysRetroactive());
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
}
