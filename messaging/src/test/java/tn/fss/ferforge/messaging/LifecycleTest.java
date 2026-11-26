package tn.fss.ferforge.messaging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.jms.DeliveryMode;
import jakarta.jms.JMSException;
import jakarta.jms.Message;
import jakarta.jms.Session;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.activemq.broker.BrokerService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Closing, delivery mode and the refusal of object messages (threat model T1). */
class LifecycleTest {

    private BrokerService broker;
    private String url;

    @BeforeEach
    void startBroker() throws Exception {
        broker = new BrokerService();
        broker.setPersistent(false);
        broker.setUseJmx(false);
        broker.setBrokerName("life-" + System.nanoTime());
        url = broker.addConnector("tcp://127.0.0.1:0").getPublishableConnectString();
        broker.start();
        broker.waitUntilStarted();
    }

    @AfterEach
    void stopBroker() throws Exception {
        broker.stop();
        broker.waitUntilStopped();
    }

    @Test
    void factoriesTrustNoPackageForObjectMessages() {
        var factory = Jms.factory(url);
        assertFalse(factory.isTrustAllPackages());
        assertTrue(factory.getTrustedPackages().isEmpty());
    }

    @Test
    void aClosedPublisherCannotSend() throws Exception {
        var publisher = new EventPublisher(url);
        publisher.close();
        assertThrows(JMSException.class, () -> publisher.publish(Topics.RANKING, "{}"));
    }

    @Test
    void aClosedSubscriberReceivesNothingMore() throws Exception {
        AtomicInteger received = new AtomicInteger();
        var first = new CountDownLatch(1);
        try (var publisher = new EventPublisher(url)) {
            var subscriber = new EventSubscriber(url, Topics.RANKING, json -> { received.incrementAndGet(); first.countDown(); });
            publisher.publish(Topics.RANKING, "{\"n\":1}");
            assertTrue(first.await(5, TimeUnit.SECONDS));
            subscriber.close();
            publisher.publish(Topics.RANKING, "{\"n\":2}");
            Thread.sleep(500);
        }
        assertEquals(1, received.get());
    }

    @Test
    void eventsAreSentNonPersistent() throws Exception {
        var factory = Jms.factory(url);
        var connection = factory.createConnection();
        try (var publisher = new EventPublisher(url)) {
            Session session = connection.createSession(false, Session.AUTO_ACKNOWLEDGE);
            var consumer = session.createConsumer(session.createTopic(Topics.RANKING));
            connection.start();
            publisher.publish(Topics.RANKING, "{}");
            Message message = consumer.receive(5000);
            assertNotNull(message);
            assertEquals(DeliveryMode.NON_PERSISTENT, message.getJMSDeliveryMode());
        } finally {
            connection.close();
        }
    }
}
